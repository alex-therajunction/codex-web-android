# F-Droid submission

The metadata in `io.github.alextherajunction.codexweb.yml` is ready to copy into
F-Droid's [fdroiddata](https://gitlab.com/fdroid/fdroiddata) repository.

## Submit

1. Fork `fdroiddata` on GitLab and clone your fork.
2. Create a branch and copy the metadata file:

   ```bash
   git checkout -b codex-web-android
   cp /path/to/codex-web-android/fdroid/io.github.alextherajunction.codexweb.yml \
     metadata/io.github.alextherajunction.codexweb.yml
   ```

3. Install `fdroidserver`, then validate and build the entry from the
   `fdroiddata` checkout:

   ```bash
   fdroid lint io.github.alextherajunction.codexweb
   fdroid build io.github.alextherajunction.codexweb:39
   ```

4. Commit and push the branch:

   ```bash
   git add metadata/io.github.alextherajunction.codexweb.yml
   git commit -m "New App: io.github.alextherajunction.codexweb"
   git push -u origin codex-web-android
   ```

5. Open a merge request against `fdroid/fdroiddata` and wait for review.

F-Droid builds and signs its own APK. The signature differs from the GitHub
release, so an existing GitHub install must be uninstalled before installing the
F-Droid build.

Suggested merge request:

- Title: `New App: io.github.alextherajunction.codexweb`
- Description: `Codex Web Android 0.1.25, Apache-2.0, Gradle build. The app requires a user-provided Codex Web server and AI model provider, so it declares the NonFreeNet anti-feature. The prebuild step supplies the version name and code because the Gradle defaults are placeholders.`

Opening the merge request requires a GitLab account; there is no authenticated
GitLab session in this workspace.

## Updates

`AutoUpdateMode` and `UpdateCheckMode` are disabled because each GitHub release
takes its `versionCode` from the GitHub Actions run number rather than from the
tag. Add a new build entry to the metadata for each release, or change the
release versioning scheme so that F-Droid can derive both values from tags.
