Upload, download, search and manage files and folders in Box, and start flows when new files arrive, without custom scripts.

## What this plugin ships

- `files.Upload`, `files.Download`, `files.Get` and `files.Delete` move and manage single files. Files above 50 MB are uploaded with Box chunked upload.
- `files.Move` moves a file to another folder and keeps its file ID and version history. `files.Copy` copies it, and the copy gets a new file ID. Both can rename the file.
- `folders.List` and `folders.Create` list a folder's items and create folders.
- `search.Search` finds content by query, file extension and owner.
- `files.Trigger` polls a folder and starts an execution for each new file.

Tasks that return many items (`folders.List`, `search.Search`) take a `fetchType`: `FETCH` returns the items in `rows`, `FETCH_ONE` returns the first one in `row`, and `STORE` writes them to Kestra internal storage and returns a `uri`.

## Authentication

Every task and the trigger accept the same connection properties. Store all credentials as secrets, e.g. `{{ secret('BOX_CLIENT_SECRET') }}`. The first method that is set wins:

1. **Developer token** (`developerToken`): quick tests only, it expires after 60 minutes.
2. **JWT** (`jwtConfig`): the contents of the JSON config file from your Box app. Add `userId` or `enterpriseId` to act as a specific subject.
3. **Client Credentials Grant** (`clientId`, `clientSecret`, plus `enterpriseId` or `userId`): the usual server-side setup.

To use client credentials, create a *Custom App* with *Server Authentication (Client Credentials Grant)* in the Box developer console, then have a Box admin authorize the app in the Admin Console. Without that authorization Box answers `unauthorized_client` even if the credentials are correct.

## Proxy

Set `proxy` on any task or the trigger to reach Box through an HTTP proxy, including the OAuth token calls. Only HTTP proxies are supported and `type: HTTP` is required, as the default `DIRECT` is rejected when an `address` is set. `port` is required, and Basic authentication is sent when both `username` and `password` are set, e.g. `password: "{{ secret('PROXY_PASSWORD') }}"`.

## Example

```yaml
id: box_upload_report
namespace: company.team

tasks:
  - id: generate
    type: io.kestra.plugin.core.storage.Write
    extension: .csv
    content: |
      id,name
      1,example

  - id: upload
    type: io.kestra.plugin.box.files.Upload
    clientId: "{{ secret('BOX_CLIENT_ID') }}"
    clientSecret: "{{ secret('BOX_CLIENT_SECRET') }}"
    enterpriseId: "{{ secret('BOX_ENTERPRISE_ID') }}"
    from: "{{ outputs.generate.uri }}"
    folderId: "0"
    name: report.csv
```

## Good to know

- Folder `0` is the root folder. Other folder IDs are the number at the end of the folder's URL in the Box web app.

## Triggers

### `files.Trigger`

Polls one folder and starts an execution when a new file lands in it.

Key properties, besides the connection properties above:

- `folderId`: the folder to watch (default `0`, the root folder).
- `interval`: time between polls (default 60 seconds, minimum 5 seconds).

Outputs, available in the flow as `{{ trigger.* }}`: `id`, `name`, `size` and `createdAt` of the file that fired.

Behavior:

- The first poll only records the folder's current state, so files already there do not fire.
- It fires one execution per poll, oldest new file first. If N files arrive between polls, the backlog takes N intervals to drain.
- Files are tracked by creation time (`created_at`). A file moved into the folder that keeps an older `created_at` is never detected.
- The position is kept in the namespace KV Store, per flow, trigger and folder, so two flows watching the same folder do not interfere.
- Subfolders are not scanned, only files directly in the folder.
