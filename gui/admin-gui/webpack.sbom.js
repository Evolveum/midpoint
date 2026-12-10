/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

// CycloneDX SBOM of the npm packages webpack puts into the bundle (sbom Maven profile, webpack --env sbom).
// Written to target/sbom-npm/bom.json; the BSI SBOM enricher merges it into the midpoint-jar SBOM
// and adds filename, hash and download URL of each package from package-lock.json.

const fs = require('fs');
const path = require('path');
const {CycloneDxWebpackPlugin} = require('@cyclonedx/webpack-plugin');

// Outside the webpack output directory, so the SBOM does not end up inside admin-gui.jar.
const SBOM_DIR = path.resolve(__dirname, 'target/sbom-npm');

/** File with the npm packages of every file the build read - input for a completeness check of the SBOM. */
const PACKAGES_FILE = path.join(SBOM_DIR, 'webpack-packages.json');

/**
 * The CycloneDX plugin sees only webpack modules. Files that Sass imports or copy-webpack-plugin copies
 * are not modules, but webpack records them (and all module files) in compilation.fileDependencies.
 * This plugin writes the npm packages of those files, so that a package the SBOM misses fails the build.
 */
class NpmPackagesOfFileDependenciesPlugin {
    apply(compiler) {
        compiler.hooks.done.tap('NpmPackagesOfFileDependencies', stats => {
            const packages = new Map();
            for (const file of stats.compilation.fileDependencies) {
                const dir = packageDir(file);
                if (!dir) {
                    continue;
                }
                if (!packages.has(dir)) {
                    const json = JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8'));
                    packages.set(dir, {name: json.name, version: json.version, files: []});
                }
                packages.get(dir).files.push(path.relative(__dirname, file).split(path.sep).join('/'));
            }
            const result = [...packages.values()].sort((a, b) => a.name.localeCompare(b.name));
            fs.mkdirSync(SBOM_DIR, {recursive: true});
            fs.writeFileSync(PACKAGES_FILE, JSON.stringify(result, null, 2) + '\n');
        });
    }
}

/** Directory of the npm package that contains the file (innermost node_modules), or undefined. */
function packageDir(file) {
    const parts = file.split(/[\\/]/);
    const idx = parts.lastIndexOf('node_modules');
    if (idx < 0) {
        return undefined;
    }
    const length = parts[idx + 1] && parts[idx + 1].startsWith('@') ? 2 : 1;
    // The scope directory itself (node_modules/@scope) is recorded too: it is not a package.
    if (parts.length < idx + 1 + length + 1) {
        return undefined;
    }
    return parts.slice(0, idx + 1 + length).join(path.sep);
}

module.exports = (outputPath) => [
    new CycloneDxWebpackPlugin({
        specVersion: '1.6',
        outputLocation: path.relative(outputPath, SBOM_DIR),
        includeWellknown: false,
        reproducibleResults: true,
        // Its XML validation needs libxmljs2, which package.json overrides with an empty package.
        // The final (merged) SBOM is validated instead.
        validateResults: false,
        rootComponentAutodetect: true,
        rootComponentType: 'library',
    }),
    new NpmPackagesOfFileDependenciesPlugin(),
];
