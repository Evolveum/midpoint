/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

// CycloneDX SBOM of the npm packages webpack puts into the bundle (sbom Maven profile, webpack --env sbom).
// Written to target/sbom-npm/bom.json; the BSI SBOM enricher merges it into the midpoint-jar SBOM
// and adds the registry download URL of each package (version checked against package-lock.json).

const path = require('path');
const {CycloneDxWebpackPlugin} = require('@cyclonedx/webpack-plugin');

// Outside the webpack output directory, so the SBOM does not end up inside admin-gui.jar.
const SBOM_DIR = path.resolve(__dirname, 'target/sbom-npm');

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
];
