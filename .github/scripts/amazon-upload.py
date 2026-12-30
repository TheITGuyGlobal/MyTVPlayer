"""Sends a release's APK and notes to the Amazon Appstore, through Amazon's App Submission API, and submits it.

Usage: amazon-upload.py <apk> <notes.txt> <versionCode> [--no-submit] [--use-open-edit] [--listing store] [--new-file]
       [--devices-off "name; name"]
Needs AMAZON_CLIENT_ID, AMAZON_CLIENT_SECRET and AMAZON_APP_ID in the environment (see RELEASING.md).

The steps:
1. Gets an access token.
2. Uses the app's open edit, or makes one. Amazon allows only one open edit for an app.
3. Replaces the old APK's file with the new one, which keeps its device list and DRM answer. If Amazon refuses that,
   the run stops and changes nothing more (the owner, 2026-12-03: a new file means a new review, with emails to
   Amazon's support). Tell the owner, who decides what to do. Only with --new-file, which needs their approval each
   time, the old APK is deleted from the edit and the new one is uploaded as a new file. Amazon needs that for a lower
   minSdk than the old APK's. It then makes the device list again, and the DRM answer can be missing: the API cannot set it.
4. Puts the notes in the "Recent changes" of every English listing. With --listing, also the text in store/listing and
   the Fire TV screenshots in store/screenshots, which replace all the listing's own.
5. Prints the devices that Amazon offers the APK to. It changes the list only to turn off the devices in --devices-off.
6. Commits the edit, which sends it to Amazon's review. --no-submit leaves the edit open, to check in the console.
An edit that is open already is used only with --use-open-edit: it can hold changes made by hand in the console. A
second run with --use-open-edit submits an edit that an earlier --no-submit run left open.
Every PUT and the commit send the ETag of the item they change (If-Match), as the API asks.
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

TOKEN_URL = "https://api.amazon.com/auth/o2/token"
API = "https://developer.amazon.com/api/appstore/v1/applications/"
APK_TYPE = "application/vnd.android.package-archive"


def fail(message):
    print(f"::error::{message}")
    sys.exit(1)


def call(method, url, token=None, body=None, headers=None):
    """Sends one request. Returns the reply's JSON (None when empty) and its ETag. An HTTP error stops the run."""
    request = urllib.request.Request(url, data=body, method=method, headers=headers or {})
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(request, timeout=600) as reply:
            text = reply.read().decode("utf-8")
            return (json.loads(text) if text.strip() else None), reply.headers.get("ETag")
    except urllib.error.HTTPError as e:
        detail = f"{method} {url.replace(API, '')}: HTTP {e.code} {e.read().decode('utf-8', 'replace')[:500]}"
        fail(detail)
    except (urllib.error.URLError, TimeoutError) as e:
        # The request may still have reached Amazon (an upload stored, say): a run again with --use-open-edit carries on.
        fail(f"{method} {url.replace(API, '')}: no answer ({e})")


def etag_of(method, url, token):
    """The ETag of what a GET returns, for the If-Match of the change that follows."""
    body, etag = call(method, url, token)
    if not etag:
        fail(f"GET {url.replace(API, '')} sent no ETag")
    return body, etag


def listing_languages(reply):
    """The language codes in a reply that lists listings. The docs show no example, so the likely shapes are read:
    {"listings": {"en-US": {...}}}, {"en-US": {...}} or [{"language": "en-US", ...}]."""
    if isinstance(reply, dict):
        reply = reply.get("listings", reply)
    if isinstance(reply, dict):
        return list(reply)
    return [item.get("language", "") for item in reply or [] if isinstance(item, dict)]


def store_listing(folder):
    """The listing's text and Fire TV screenshots, from the store folder."""
    def text(name):
        return (folder / "listing" / name).read_text(encoding="utf-8").strip()

    pictures = sorted((folder / "screenshots").glob("*.png"))
    if not 3 <= len(pictures) <= 10:
        fail(f"Amazon takes 3 to 10 Fire TV screenshots, not {len(pictures)}")
    return {
        "title": text("title.txt"),
        "shortDescription": text("short-description.txt"),
        "fullDescription": text("full-description.txt"),
        "featureBullets": text("amazon-bullets.txt").splitlines(),
        "keywords": [word.strip() for word in text("amazon-keywords.txt").split(",")],
    }, pictures


def replace_screenshots(listing_url, pictures, token):
    """Puts the pictures in the place of the listing's Fire TV screenshots, in the order of their names."""
    url = f"{listing_url}/firetv-screenshots"
    _, etag = etag_of("GET", url, token)
    call("DELETE", url, token, headers={"If-Match": etag})
    for picture in pictures:
        _, etag = etag_of("GET", url, token)
        call("POST", f"{url}/upload", token, picture.read_bytes(), {
            "Content-Type": "application/octet-stream",
            "If-Match": etag,
        })
        print(f"  {picture.name}")


def print_devices(edits, token):
    """Prints each Amazon device with its status, and the reason when Amazon gives one. A failure does not stop the run."""
    try:
        for apk in call("GET", f"{edits}/apks", token)[0] or []:
            targeting = call("GET", f"{edits}/apks/{apk['id']}/targeting", token)[0] or {}
            print(f"The devices of versionCode {apk.get('versionCode')}:")
            for device in targeting.get("amazonDevices") or []:
                reason = device.get("reason")
                print(f"  {device.get('name')}: {device.get('status')}{f' {json.dumps(reason)}' if reason else ''}")
            print(f"  Other Android devices: {targeting.get('otherAndroidDevices')}")
    except (SystemExit, Exception) as e:
        print(f"The device list could not be read ({type(e).__name__}): check it in the Developer Console")


def turn_off(edits, names, token):
    """Takes the devices with these names off the list that Amazon offers the APK to. A name that is not there stops the run."""
    for apk in call("GET", f"{edits}/apks", token)[0] or []:
        url = f"{edits}/apks/{apk['id']}/targeting"
        targeting, etag = etag_of("GET", url, token)
        for name in names:
            found = [d for d in targeting.get("amazonDevices") or [] if d.get("name") == name]
            if not found:
                fail(f"Amazon has no device '{name}'")
            for device in found:
                if device.get("status") == "TARGETING":
                    device["status"] = "NOT_TARGETING"
        call("PUT", url, token, json.dumps(targeting).encode(), {"Content-Type": "application/json", "If-Match": etag})


def main():
    parser = argparse.ArgumentParser(description="Sends a release's APK and notes to the Amazon Appstore.")
    parser.add_argument("apk")
    parser.add_argument("notes")
    parser.add_argument("version_code", type=int)
    parser.add_argument("--no-submit", action="store_true", help="leave the edit open, unsubmitted")
    parser.add_argument("--use-open-edit", action="store_true", help="carry on in an edit that is open already")
    parser.add_argument("--listing", type=Path, help="the folder with the listing's text and screenshots, to send too")
    parser.add_argument("--new-file", action="store_true", help="delete the old APK from the edit first (ask the owner)")
    parser.add_argument("--devices-off", default="", help="names of devices not to offer the app to, with ; between them")
    args = parser.parse_args()
    apk_path, notes_path, version_code, submit = args.apk, args.notes, args.version_code, not args.no_submit
    names = ("AMAZON_CLIENT_ID", "AMAZON_CLIENT_SECRET", "AMAZON_APP_ID")
    missing = [n for n in names if not os.environ.get(n)]
    if missing:
        fail(f"No {', '.join(missing)} secret (see RELEASING.md)")
    notes = open(notes_path, encoding="utf-8").read().strip()
    # Read before anything is sent, so that a fault in them changes nothing at Amazon.
    text, pictures = store_listing(args.listing) if args.listing else ({}, [])

    form = urllib.parse.urlencode({
        "grant_type": "client_credentials",
        "client_id": os.environ["AMAZON_CLIENT_ID"],
        "client_secret": os.environ["AMAZON_CLIENT_SECRET"],
        "scope": "appstore::apps:readwrite",
    }).encode()
    reply, _ = call("POST", TOKEN_URL, body=form, headers={"Content-Type": "application/x-www-form-urlencoded"})
    token = reply["access_token"]
    app = API + os.environ["AMAZON_APP_ID"]

    # The open edit, if there is one ({} when none), else a new one: a copy of the live app.
    edit, _ = call("GET", f"{app}/edits", token)
    if edit and edit.get("id"):
        if edit.get("status") != "IN_PROGRESS":
            fail(f"The open edit is {edit.get('status')}: wait until Amazon's review of it ends")
        # An open edit can hold changes made by hand in the Developer Console: a commit would submit them too.
        if not args.use_open_edit:
            fail("The app has an open edit: finish or delete it in the Developer Console, or run with 'Use open edit'")
        print(f"Using the open edit {edit['id']}")
    else:
        edit, _ = call("POST", f"{app}/edits", token)
        print(f"Made the edit {edit['id']}")
    edits = f"{app}/edits/{edit['id']}"

    # The release's APK replaces the file of the one APK in the edit. Anything else stops the run: a new file or a
    # deleted APK needs the owner's approval first.
    apks, _ = call("GET", f"{edits}/apks", token)
    apks = apks or []
    print("The edit's APKs: " + ", ".join(f"{a.get('id')} ({a.get('versionCode')}, {a.get('name')})" for a in apks))
    if any(a.get("versionCode") == version_code for a in apks):
        print(f"The edit has versionCode {version_code} already")
    elif args.new_file:
        if any(a.get("versionCode", 0) > version_code for a in apks):
            fail(f"Amazon already has an APK newer than {version_code}")
        # The old APKs go first: Amazon checks a new APK against those in the edit. Their device list goes in the log.
        print_devices(edits, token)
        with open(apk_path, "rb") as f:
            data = f.read()
        for old in apks:
            _, etag = etag_of("GET", f"{edits}/apks/{old['id']}", token)
            call("DELETE", f"{edits}/apks/{old['id']}", token, headers={"If-Match": etag})
            print(f"Deleted versionCode {old.get('versionCode')} from the edit")
        call("POST", f"{edits}/apks/upload", token, data, {
            "Content-Type": APK_TYPE,
            "fileName": os.path.basename(apk_path),
        })
        print(f"Uploaded versionCode {version_code} as a new file")
    elif len(apks) != 1:
        fail(f"The edit has {len(apks)} APKs, not 1: nothing was changed. Ask the owner what to do")
    else:
        old = apks[0]
        if old.get("versionCode", 0) > version_code:
            fail(f"Amazon already has versionCode {old.get('versionCode')}, newer than {version_code}")
        _, etag = etag_of("GET", f"{edits}/apks/{old['id']}", token)
        with open(apk_path, "rb") as f:
            data = f.read()
        call("PUT", f"{edits}/apks/{old['id']}/replace", token, data, {"Content-Type": APK_TYPE, "If-Match": etag})
        print(f"Replaced versionCode {old.get('versionCode')} with {version_code}")

    # The notes are English only (the owner's rule), so only the English listings get them.
    languages = [code for code in listing_languages(call("GET", f"{edits}/listings", token)[0]) if code.startswith("en")]
    if not languages:
        fail("No English listing in the edit")
    for code in languages:
        listing, etag = etag_of("GET", f"{edits}/listings/{code}", token)
        listing.update(text, recentChanges=notes)
        call("PUT", f"{edits}/listings/{code}", token, json.dumps(listing).encode(), {
            "Content-Type": "application/json",
            "If-Match": etag,
        })
        print(f"Recent changes{' and the text' if text else ''} set for {code}")
        if pictures:
            print(f"The Fire TV screenshots for {code}:")
            replace_screenshots(f"{edits}/listings/{code}", pictures, token)

    devices_off = [name.strip() for name in args.devices_off.split(";") if name.strip()]
    if devices_off:
        turn_off(edits, devices_off, token)
    print_devices(edits, token)

    if not submit:
        print("The edit stays open (--no-submit): check it in the Developer Console")
        return
    _, etag = etag_of("GET", f"{app}/edits", token)
    call("POST", f"{edits}/commit", token, b"", {"If-Match": etag})
    print("Submitted: Amazon reviews it, then publishes it (this can take some hours)")


if __name__ == "__main__":
    main()
