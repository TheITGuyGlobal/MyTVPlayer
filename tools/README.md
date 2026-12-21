# Tools

## provider-snapshot.sh

This script saves a copy of an Xtream provider's lists and guide, to test the app with real data. The copies are
private. Do not commit them, and do not put them in a public place.

### Run it

```bash
tools/provider-snapshot.sh layer7
```

- The name (here `layer7`) tells apart the copies of different providers. Without a name, the script uses
  `PROVIDER_NAME`, else "provider".
- The first time, the script asks for the server, the user name and the password. It keeps them in `.env` in the
  repository's root folder. Git ignores `.env`.
- The script writes `layer7-<date and time>.zip` to `provider-snapshots/`. Git ignores that folder.

### Upload the copies automatically

The script can upload each zip to the private GitHub repository
[TheITGuyGlobal/iptv-snapshots](https://github.com/TheITGuyGlobal/iptv-snapshots), as a release of its own. A release
file can be up to 2 GB, and release files are free. Claude sessions can download them at any size. They cannot
download files over 10 MB from Google Drive.

Do these steps one time, on the computer that runs the script.

1. Install the GitHub CLI, `gh`:
   - Windows: `winget install GitHub.cli`
   - macOS: `brew install gh`
   - Linux: see https://github.com/cli/cli#installation
2. Sign in to GitHub. Choose GitHub.com, HTTPS, and sign in with a web browser:

   ```bash
   gh auth login
   ```

3. Check that you can see the repository. This prints `true`:

   ```bash
   gh repo view TheITGuyGlobal/iptv-snapshots --json isPrivate --jq .isPrivate
   ```

4. Add this line to `.env` in the repository's root folder:

   ```bash
   SNAPSHOT_REPO=TheITGuyGlobal/iptv-snapshots
   ```

After that, each run uploads its zip as a release called `layer7-<date and time>`. To stop the uploads, remove the
`SNAPSHOT_REPO` line from `.env`.

The script uploads nothing to a repository that is not private.

### If the upload fails

- "gh is not installed": install gh (step 1), or remove `SNAPSHOT_REPO` from `.env`.
- An error about authentication: run `gh auth login` again.
- The zip is still in `provider-snapshots/` after a failed upload. Upload it by hand (use the zip's name without
  `.zip` as the release name):

  ```bash
  gh release create <name> provider-snapshots/<name>.zip --repo TheITGuyGlobal/iptv-snapshots --title <name> --notes "Provider snapshot"
  ```

  You can also upload it in the browser: open the repository, then Releases, then "Draft a new release".

### How a Claude session downloads a copy

A Claude session can read the repository with its GitHub access. Attach `TheITGuyGlobal/iptv-snapshots` to the
session, then list the copies and download one by its file id:

```bash
gh api repos/TheITGuyGlobal/iptv-snapshots/releases --jq '.[] | "\(.tag_name) \(.assets[0].id)"'
gh api repos/TheITGuyGlobal/iptv-snapshots/releases/assets/<id> -H 'Accept: application/octet-stream' > snapshot.zip
```

A cloud session cannot create releases ("not permitted for this session type"), so the uploads come from the
script on your computer.
