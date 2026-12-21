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
- The script writes two files to `provider-snapshots/`:
  - `layer7-<date and time>.zip`: the whole copy.
  - `layer7-<date and time>-categories.zip`: only the three category lists. This file is small, so Claude's Google
    Drive connector can read it. That connector reads files of 10 MB at most.

### Copy the files to Google Drive automatically

The script can copy both files to a Google Drive folder with [rclone](https://rclone.org). Do these steps one time,
on the computer that runs the script.

1. Install rclone:
   - Windows: `winget install Rclone.Rclone`
   - macOS: `brew install rclone`
   - Linux: `sudo apt install rclone`, or see https://rclone.org/install/
2. Make a remote for Google Drive:

   ```bash
   rclone config
   ```

   - Type `n` for a new remote, and give it the name `gdrive`.
   - For the storage type, choose Google Drive (`drive`).
   - Leave `client_id` and `client_secret` empty.
   - For the scope, choose `1` (full access to all files).
   - Leave the other questions at their defaults. When rclone asks about the browser, answer `y`. Then sign in to
     Google in the browser that opens.
   - Answer `n` to "Configure this as a Shared Drive".
3. Check that the remote works. This lists the folders at the top of your Drive:

   ```bash
   rclone lsd gdrive:
   ```

4. Add this line to `.env` in the repository's root folder:

   ```bash
   SNAPSHOT_REMOTE=gdrive:IPTV-snapshots
   ```

   `IPTV-snapshots` is the Drive folder. rclone makes it if it is not there.

After that, each run copies both zips to `IPTV-snapshots`. To stop the copies, remove the `SNAPSHOT_REMOTE` line
from `.env`.

### If the copy fails

- "rclone is not installed": install rclone (step 1), or remove `SNAPSHOT_REMOTE` from `.env`.
- An error about a token, or "invalid_grant": the Google sign-in has expired. Run this command, then sign in again:

  ```bash
  rclone config reconnect gdrive:
  ```

- The zips are still in `provider-snapshots/` after a failed copy. Upload them by hand, or run the copy again:

  ```bash
  rclone copy provider-snapshots/<file name>.zip gdrive:IPTV-snapshots
  ```
