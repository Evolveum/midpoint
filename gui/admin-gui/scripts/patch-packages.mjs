/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

/*
 * Applies and creates patches of npm packages in node_modules (replacement for custompatch).
 * How to use it: see README.md next to this script.
 *
 *   node scripts/patch-packages.mjs                 apply all patches/*.patch (run by "prepare")
 *   node scripts/patch-packages.mjs create <pkg>... create patches/<pkg>#<version>.patch from your
 *                                                   edits in node_modules/<pkg>
 *
 * Patch files are named <package>#<version>.patch ("/" in a scoped name becomes "+") and contain
 * unified diffs with paths relative to node_modules, e.g. "admin-lte/dist/js/adminlte.esm.js".
 *
 * "create" downloads the pristine package with "npm pack" and unpacks it with the system tar
 * (Windows 10+, macOS and Linux have one); without tar it lets npm unpack it instead.
 */

import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { applyPatch, createTwoFilesPatch, parsePatch, reversePatch } from 'diff';

const projectDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const nodeModulesDir = path.join(projectDir, 'node_modules');
const patchDir = path.join(projectDir, 'patches');

const PACKAGE_NAME = /^(@[a-z0-9][a-z0-9._~-]*\/)?[a-z0-9][a-z0-9._~-]*$/;
const VERSION = /^[0-9A-Za-z.+-]+$/;

function fail(message) {
    console.error(`ERROR: ${message}`);
    process.exit(1);
}

function installedVersion(packageName) {
    const packageJson = path.join(nodeModulesDir, packageName, 'package.json');
    if (!fs.existsSync(packageJson)) {
        return null;
    }
    return JSON.parse(fs.readFileSync(packageJson, 'utf8')).version;
}

/** Resolves a path from a patch to a file inside node_modules/<packageName>, refusing anything outside. */
function resolvePatchedFile(packageName, patchPath) {
    const relative = patchPath.replaceAll('\\', '/').replace(/^\/+/, '');
    const packageRoot = path.join(nodeModulesDir, packageName);
    const file = path.resolve(nodeModulesDir, relative);
    if (!packageRoot.startsWith(nodeModulesDir + path.sep) || !file.startsWith(packageRoot + path.sep)) {
        throw new Error(`path "${patchPath}" is not inside package ${packageName}`);
    }
    return file;
}

function applyAll() {
    if (!fs.existsSync(patchDir)) {
        console.log('No patches folder, nothing to apply.');
        return;
    }
    const patchFiles = fs.readdirSync(patchDir).filter((f) => f.endsWith('.patch')).sort();
    const errors = [];
    console.log(`Applying ${patchFiles.length} package patch(es).`);

    for (const patchFile of patchFiles) {
        const match = /^(.+)#(.+)\.patch$/.exec(patchFile);
        if (!match) {
            errors.push(`${patchFile}: name must be <package>#<version>.patch`);
            continue;
        }
        const packageName = match[1].replaceAll('+', '/');
        const patchVersion = match[2];

        if (!PACKAGE_NAME.test(packageName)) {
            errors.push(`${patchFile}: "${packageName}" is not a valid package name`);
            continue;
        }
        if (!VERSION.test(patchVersion)) {
            errors.push(`${patchFile}: "${patchVersion}" is not a valid version`);
            continue;
        }
        const version = installedVersion(packageName);
        if (version === null) {
            errors.push(`${patchFile}: package ${packageName} is not installed (remove the patch if it is no longer needed)`);
            continue;
        }
        if (version !== patchVersion) {
            errors.push(`${patchFile}: installed ${packageName} is ${version}, the patch is for ${patchVersion}; `
                + `redo the change and run "npm run patch:create -- ${packageName}"`);
            continue;
        }

        let filePatches;
        try {
            // A Windows checkout with core.autocrlf may give the patch CRLF line endings.
            filePatches = parsePatch(fs.readFileSync(path.join(patchDir, patchFile), 'utf8').replaceAll('\r\n', '\n'));
        } catch (e) {
            errors.push(`${patchFile}: cannot be parsed: ${e.message}`);
            continue;
        }
        for (const filePatch of filePatches) {
            const patchPath = filePatch.newFileName ?? filePatch.oldFileName;
            let file;
            try {
                file = resolvePatchedFile(packageName, patchPath);
            } catch (e) {
                errors.push(`${patchFile}: ${e.message}`);
                continue;
            }
            const label = path.relative(projectDir, file).replaceAll('\\', '/');
            if (!fs.existsSync(file)) {
                errors.push(`${patchFile}: ${label} does not exist`);
                continue;
            }
            const content = fs.readFileSync(file, 'utf8');
            const patched = applyPatch(content, filePatch);
            if (patched !== false) {
                fs.writeFileSync(file, patched, 'utf8');
                console.log(`  patched ${label}`);
            } else if (applyPatch(content, reversePatch(filePatch)) !== false) {
                console.log(`  already patched ${label}`);
            } else {
                errors.push(`${patchFile}: does not apply to ${label}`);
            }
        }
    }

    if (errors.length > 0) {
        fail(`Patching failed:\n  ${errors.join('\n  ')}`);
    }
}

function run(command, args, cwd) {
    return spawnSync(command, args, { cwd, encoding: 'utf8', shell: false });
}

/** Finds npm-cli.js: of the npm running this script ("npm run"), or the one installed with this node. */
function findNpmCli() {
    const nodeDir = path.dirname(process.execPath);
    const candidates = [
        process.env.npm_execpath,
        path.join(nodeDir, 'node_modules', 'npm', 'bin', 'npm-cli.js'), // Windows layout
        path.join(nodeDir, '..', 'lib', 'node_modules', 'npm', 'bin', 'npm-cli.js'), // Unix layout
    ];
    return candidates.find((c) => c && c.endsWith('.js') && fs.existsSync(c));
}

/** Runs npm with the current node, falling back to npm from PATH. */
function npm(args, cwd) {
    const npmCli = findNpmCli();
    const result = npmCli
        ? run(process.execPath, [npmCli, ...args], cwd)
        : process.platform === 'win32'
            // npm is a .cmd on Windows, which Node only starts through a shell; arguments are validated
            ? spawnSync(`npm ${args.join(' ')}`, { cwd, encoding: 'utf8', shell: true })
            : run('npm', args, cwd);
    if (result.error || result.status !== 0) {
        // Thrown, not fail(): process.exit() would skip the cleanup of the work directory in create().
        throw new Error(`npm ${args.join(' ')} failed:\n${result.error?.message ?? ''}${result.stderr ?? ''}`);
    }
    return result.stdout;
}

/** Downloads packageName@version and returns the directory with its pristine files. */
function fetchPristine(packageName, version, workDir) {
    const spec = `${packageName}@${version}`;
    const packed = JSON.parse(npm(['pack', spec, '--json', '--ignore-scripts', '--pack-destination', '.'], workDir));
    const tarball = packed[0].filename;

    // Relative tarball name and cwd: GNU tar (e.g. from Git for Windows) would read "C:\..." as a remote host.
    const tar = run('tar', ['-xzf', tarball], workDir);
    if (!tar.error && tar.status === 0) {
        return path.join(workDir, 'package');
    }
    console.log(`  system tar not usable (${tar.error?.message ?? tar.stderr.trim()}), letting npm unpack ${spec}`);
    const installDir = path.join(workDir, 'npm-install');
    fs.mkdirSync(installDir);
    npm(['install', spec, '--prefix', '.', '--no-save', '--no-package-lock', '--ignore-scripts',
        '--legacy-peer-deps', '--no-audit', '--no-fund'], installDir);
    return path.join(installDir, 'node_modules', packageName);
}

/** Lists regular files under dir (relative, "/"-separated), skipping nested node_modules and symlinks. */
function listFiles(dir, prefix = '') {
    const files = [];
    for (const entry of fs.readdirSync(path.join(dir, prefix), { withFileTypes: true })) {
        const relative = prefix ? `${prefix}/${entry.name}` : entry.name;
        if (entry.isDirectory() && entry.name !== 'node_modules') {
            files.push(...listFiles(dir, relative));
        } else if (entry.isFile()) {
            files.push(relative);
        }
    }
    return files;
}

function create(packageNames) {
    if (packageNames.length === 0) {
        fail('Usage: node scripts/patch-packages.mjs create <package>...');
    }
    for (const packageName of packageNames) {
        if (!PACKAGE_NAME.test(packageName)) {
            fail(`"${packageName}" is not a valid package name`);
        }
        const version = installedVersion(packageName);
        if (version === null) {
            fail(`${packageName} is not installed in node_modules`);
        }
        if (!VERSION.test(version)) {
            fail(`${packageName} has an unexpected version "${version}"`);
        }

        console.log(`Creating patch for ${packageName}@${version}`);
        const workDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mp-patch-'));
        try {
            const pristineDir = fetchPristine(packageName, version, workDir);
            const installedDir = path.join(nodeModulesDir, packageName);
            const pristineFiles = new Set(listFiles(pristineDir));
            const installedFiles = new Set(listFiles(installedDir));

            let patch = '';
            for (const file of [...installedFiles].sort()) {
                if (file === 'package.json') {
                    continue; // npm may rewrite it on install
                }
                if (!pristineFiles.has(file)) {
                    console.warn(`  WARNING: new file ${file} is not supported, skipped`);
                    continue;
                }
                const oldContent = fs.readFileSync(path.join(pristineDir, file), 'utf8');
                const newContent = fs.readFileSync(path.join(installedDir, file), 'utf8');
                if (oldContent === newContent) {
                    continue;
                }
                if (newContent.includes('\0') || oldContent.includes('\0')) {
                    console.warn(`  WARNING: binary file ${file} is not supported, skipped`);
                    continue;
                }
                const name = `${packageName}/${file}`;
                patch += createTwoFilesPatch(name, name, oldContent, newContent);
                console.log(`  changed ${file}`);
            }
            for (const file of pristineFiles) {
                if (!installedFiles.has(file)) {
                    console.warn(`  WARNING: deleted file ${file} is not supported, skipped`);
                }
            }

            const patchFile = path.join(patchDir, `${packageName.replace('/', '+')}#${version}.patch`);
            const patchLabel = path.relative(projectDir, patchFile).replaceAll('\\', '/');
            if (patch === '') {
                if (fs.existsSync(patchFile)) {
                    // The edits were undone, so the old patch would keep re-applying them.
                    fs.rmSync(patchFile);
                    console.log(`  no changes in node_modules/${packageName}, removed ${patchLabel}`);
                } else {
                    console.log(`  no changes in node_modules/${packageName}, nothing written`);
                }
                continue;
            }
            fs.mkdirSync(patchDir, { recursive: true });
            fs.writeFileSync(patchFile, patch, 'utf8');
            console.log(`  wrote ${patchLabel}`);
        } finally {
            fs.rmSync(workDir, { recursive: true, force: true });
        }
    }
}

const [command, ...args] = process.argv.slice(2);
try {
    if (command === undefined) {
        applyAll();
    } else if (command === 'create') {
        create(args);
    } else {
        fail(`Unknown command "${command}". Use no arguments to apply patches, or "create <package>...".`);
    }
} catch (e) {
    fail(e.message);
}
