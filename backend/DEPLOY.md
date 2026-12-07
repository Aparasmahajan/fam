# Fam backend — setup & deploy runbook

No secrets in this file. The repo is public, so don't record the live web app URL or IDs here either (see "Current deployment").

## One-time setup (sheet owner, ~10 min)

1. **Firebase** (Spark/free plan): create a project → add the Android app `com.fam.app` with the debug and release SHA-1 → download `google-services.json` into `android/app/` (gitignored). Note the **project ID** and **project number**.
2. **clasp**
   ```sh
   npm i -g @google/clasp
   clasp login
   cd backend/apps-script
   clasp create --type sheets --title "Fam DB" --rootDir .
   ```
   Turn on the Apps Script API first (https://script.google.com/home/usersettings), or `create` makes the sheet and then fails on the script. Don't retry with `--parentId`: with `--type sheets`, clasp 2.4 ignores it and makes a second sheet. Delete the orphan sheet instead.
   This creates the spreadsheet + bound script and writes `.clasp.json` (gitignored). `clasp create` may overwrite `appsscript.json`: if it does, restore it from git (`git checkout appsscript.json`, once committed) or copy it back from this repo.
3. **Link GCP project**: Apps Script editor → Project Settings → Google Cloud Platform project → change to the Firebase **project number** (needed for FCM in Phase 2).
4. **Push code**: `npm install && npm test && clasp push`.
5. **Run `setup`**: in the Apps Script editor, pick `setup` in the function dropdown (it defaults to the first function in the file, `missingHeaders`) → Run → grant the scopes. It is safe to run again: it only adds missing tabs, columns and Config keys.
   - Check that the spreadsheet has the tabs Users, Groups, Members, Latest, Places, Events and Config.
   - Put the Firebase project ID into the Config `fcm_project_id` row.
   - `create_code` (Config tab) is what a first-time user needs to create a group. Share it privately.
6. **Deploy the web app**: Deploy → New deployment → type *Web app* → Execute as **Me**, Who has access **Anyone** → copy the `/exec` URL. Or with clasp: `clasp deploy -d "v1"`.
7. Record the URL and deployment ID below. Put the URL in `android/local.properties` as `fam.endpoint=<url>` (see `android/README.md`).

## Smoke test

```sh
curl -sL "$FAM_URL" -H 'Content-Type: application/json' \
  -d '{"v":1,"action":"health","reqId":"smoke-1","app":1,"data":{}}'
# → {"ok":true,"v":1,"serverTime":...,"data":{"apiVersion":1,"appMinVersion":1}}
```
`-L` matters: Apps Script answers with a 302 redirect to `script.googleusercontent.com`.
Don't add `-X POST`: it forces POST on the redirected request too, which fails. With `-d` alone, curl POSTs first and then follows the redirect with a GET, which is what Apps Script expects.

## Releasing a new backend version

Always reuse the same deployment ID so the `/exec` URL never changes:
```sh
npm test && clasp push && clasp deploy -i "$DEPLOYMENT_ID" -d "<what changed>"
```

## Current deployment

The repo is public, so the live URL and IDs are not recorded here. The owner keeps them in the local `context.md` (gitignored) under "Deployment".
