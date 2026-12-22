/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

// CycloneDX SBOM of the npm packages webpack puts into the bundle (sbom Maven profile, webpack --env sbom).
// Written to target/sbom-npm/bom.json; the BSI SBOM enricher merges it into the midpoint-jar SBOM
// and adds the registry download URL of each package (version checked against package-lock.json).
//
// The plugin sees webpack modules only, not what Sass imports (Bootstrap, DataTables). So all packages webpack read
// files from are written to target/sbom-npm/packages.json too, and the enricher checks that none is missing.

const fs = require('fs');
const path = require('path');
const {CycloneDxWebpackPlugin} = require('@cyclonedx/webpack-plugin');

// Outside the webpack output directory, so the SBOM does not end up inside admin-gui.jar.
const SBOM_DIR = path.resolve(__dirname, 'target/sbom-npm');

const NODE_MODULES = '/node_modules/';

// Directory of the package the file belongs to, null for our own files. package.json is read when resolving, also for
// packages nothing is used from.
function packageDir(file) {
    const f = file.replace(/\\/g, '/');
    const i = f.lastIndexOf(NODE_MODULES);
    if (i < 0 || f.endsWith('/package.json') || !fs.statSync(file, {throwIfNoEntry: false})?.isFile()) {
        return null;
    }
    const parts = f.slice(i + NODE_MODULES.length).split('/');
    return f.slice(0, i + NODE_MODULES.length) + parts.slice(0, parts[0].startsWith('@') ? 2 : 1).join('/');
}

function describe(dir) {
    const p = JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8'));
    const repository = p.repository?.url ?? p.repository;
    return {
        name: p.name,
        version: p.version,
        path: path.relative(__dirname, dir).replace(/\\/g, '/'),
        description: p.description,
        license: p.license?.type ?? p.license,
        homepage: p.homepage,
        // "owner/name" is short for GitHub
        repository: /^[\w.-]+\/[\w.-]+$/.test(repository) ? `https://github.com/${repository}` : repository,
    };
}

class PackagesReadPlugin {
    apply(compiler) {
        compiler.hooks.done.tap('PackagesReadPlugin', ({compilation}) => {
            const dirs = new Set([...compilation.fileDependencies].map(packageDir).filter(Boolean));
            const packages = [...dirs].sort().map(describe);
            fs.mkdirSync(SBOM_DIR, {recursive: true});
            fs.writeFileSync(path.join(SBOM_DIR, 'packages.json'), JSON.stringify({packages}, null, 2) + '\n');
        });
    }
}

module.exports = (outputPath) => [
    new PackagesReadPlugin(),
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
];
