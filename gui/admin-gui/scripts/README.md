# Patching npm packages

`patch-packages.mjs` makes small changes to third-party npm packages in `node_modules`, so we don't have to fork them.
The patches live in [`../patches`](../patches).
The script replaces `@smushytaco/custompatch`, which pulled in about 80 extra packages (among them `tar`, `pacote` and `node-gyp`).
It reads the same patch files and needs only the `diff` package.

## Applying patches

You don't need to do anything.
The `prepare` script in `package.json` applies all patches on every `npm install` and `npm ci`, so the Maven build applies them too.

To apply them by hand, run this from `gui/admin-gui`:

```
node scripts/patch-packages.mjs
```

A patch that is already applied is reported as `already patched` and left alone, so running the script again is safe.

The install **fails** when a patch cannot be applied, or when the installed version of a package differs from the version in the patch file name.
Then the patch has to be recreated, as described in [Upgrading a patched package](#upgrading-a-patched-package).

## Creating a patch

1. Make sure `node_modules` is up to date: `npm install`.
2. Edit the files you need in `node_modules/<package>/`.
3. Run this from `gui/admin-gui`:

   ```
   npm run patch:create -- <package>
   ```

   For example: `npm run patch:create -- bootstrap-multiselect`. You can name more packages at once.
4. Check the new `patches/<package>#<version>.patch` and commit it.
5. Check that it applies to a clean install: run `npm ci`, look for `patched ...` in the output, and build.

`create` downloads the original package from the registry (`npm pack`), compares it with `node_modules/<package>`, and writes every difference into the patch.
That works the same for a package that already has a patch: `npm install` has already applied it, so make your extra edits on top and run `create` again.
The file is rewritten and still contains the old changes.
If `node_modules/<package>` no longer differs from the original, `create` deletes the patch file.

To unpack the package, `create` uses the system `tar`, which Windows 10+, macOS and Linux all have.
If no `tar` is found, it lets npm unpack the package instead, which is slower but gives the same result.
Downloads use your npm configuration (registry, proxy) and need network access.
Applying patches needs neither `tar` nor network access.

## Upgrading a patched package

When you upgrade a patched package, the install fails with a message such as:

```
bootstrap#5.3.8.patch: installed bootstrap is 5.3.9, the patch is for 5.3.8; redo the change and run "npm run patch:create -- bootstrap"
```

1. Delete the old patch file (`patches/bootstrap#5.3.8.patch`) and run `npm install` again.
2. Check whether the new version still needs the change. It may be fixed upstream; if so, you are done.
3. Otherwise, make the change again in `node_modules/<package>/` and create the patch as described above.

## Removing a patch

Delete the file from `patches/` and run `npm ci`.
`npm ci` reinstalls the package from the registry, so the change is gone.
Plain `npm install` does not reinstall a package that is already there.

## Patch files

- The name is `<package>#<version>.patch`. In a scoped name, `/` becomes `+`, so `@scope/pkg` 1.2.3 is `@scope+pkg#1.2.3.patch`.
- The content is a unified diff with paths relative to `node_modules`, such as `bootstrap/scss/_containers.scss`.
  Patches made with `git diff` work if their paths have this form (no `a/` and `b/` prefixes).
- A patch can only change files inside its own package.

## Limitations

- `create` only handles changes to existing text files.
  It warns about and skips added, deleted and binary files, and it ignores `package.json`.
- Edit files with their original line endings. If your editor converts a whole file to CRLF, the patch will contain the whole file.
