# Sync server

Everything that runs in containers for Little Often sync. Compose starts two containers:

| Container | Source | What it does |
|---|---|---|
| `sync` | [`sync/`](sync) (`app.py`, `Dockerfile`) | User accounts and one journal per account, in SQLite (Docker volume `sync-data`). Python standard library only. Keeps the last 50 revisions of each journal. |
| `cloudflared` | official `cloudflare/cloudflared` image | Connects outbound to Cloudflare and forwards your public hostname to `http://sync:8080`. No ports are opened on your machine. |

```
server/
├── docker-compose.yml   # both containers
├── .env.example         # copy to .env (never committed)
└── sync/
    ├── app.py
    └── Dockerfile
```

## Setup with Cloudflare Tunnel

You need a domain added to your Cloudflare account.

1. **Create the tunnel.** In the Cloudflare dashboard, go to Networking → Tunnels → Create a tunnel → Cloudflared, and give it a name.
   The dashboard then shows a `docker run cloudflare/cloudflared ... --token eyJ...` command. **Don't run it.** Compose runs cloudflared for you. Copy only the token after `--token`.
2. **Configure.**
   ```sh
   cp .env.example .env
   ```
   In `.env`, set `TUNNEL_TOKEN=<token from step 1>`. Leave `ALLOW_SIGNUP=true` for now (see *Accounts* below).
3. **Start.**
   ```sh
   docker compose up -d --build
   docker compose logs -f cloudflared   # wait for "Registered tunnel connection"
   ```
   The dashboard now shows the connector as Healthy.
4. **Route.** Go to Networking → Tunnels → your tunnel → **Routes** → add a **Published application**. Set subdomain `goals` (or anything you like), choose your domain, and set Service URL `http://sync:8080`.
   Use `sync:8080`, not `localhost`. `sync` is the container name on the Compose network. Don't use a "Hostname route" (that type is for private networks). The domain must use Cloudflare's nameservers and show as Active.
5. **Check.** `https://goals.<yourdomain>/healthz` should return `ok`.
6. **App.** Create an account on the login screen. On other devices, log in with the same username and password.

**Build the app with the server built in:** add `sync.url=https://goals.<yourdomain>` to `../local.properties` and run `./gradlew :androidApp:assembleDebug`. The login screen then only asks for a username and password. Rebuilding with a new `sync.url` moves logged-in phones to the new address. No secrets are built into the APK.

If you add Cloudflare Access to this hostname, give it a bypass policy. The app does its own login and can't pass an Access login page.

### Without a domain (testing only)

```sh
docker build -t little-often-sync sync
docker run -d --name lo-sync -p 127.0.0.1:8080:8080 -v lo-data:/data little-often-sync
docker run --rm --network host cloudflare/cloudflared:2026.11.2 tunnel --url http://localhost:8080
```
The last command prints a temporary `https://*.trycloudflare.com` address. It changes on every restart, so you'd have to re-enter it in the app.

## Web app

The server allows `https://roguecat0.github.io` when `CORS_ORIGINS` is missing or blank. To replace that default, set `CORS_ORIGINS` in `.env` to a comma-separated list of origins including the scheme and optional port, without paths. Set it to `none` to disable cross-origin browser access.

After pulling the changes, rebuild the API from the `server` directory and check the login preflight against your API hostname.

```sh
docker compose up -d --build sync
curl -i -X OPTIONS -H 'Origin: https://roguecat0.github.io' -H 'Access-Control-Request-Method: POST' https://oftenapp.aggra.eu/v1/login
```

Expect HTTP 204 with `Access-Control-Allow-Origin: https://roguecat0.github.io`. The GitHub Pages workflow only deploys the web app.

If the hostname is behind Cloudflare Access, its bypass policy also has to cover these `OPTIONS` requests.

## Accounts

- **Sign-up from the app** is allowed while `ALLOW_SIGNUP=true`. Anyone who can reach your hostname could then create an account, so once your accounts exist, set `ALLOW_SIGNUP=false` in `.env` and run `docker compose up -d`.
- **Manage accounts** from the command line (works with sign-up closed):
  ```sh
  docker compose exec sync python app.py users            # list accounts
  docker compose exec sync python app.py adduser <name>   # create (asks for a password)
  docker compose exec sync python app.py passwd <name>    # reset password; signs out all their devices
  docker compose exec sync python app.py deluser <name>   # delete account and journal
  ```
- **Security:** passwords are stored as salted scrypt hashes and session tokens only as SHA-256 hashes. After 10 failed logins, the IP address and the username are each blocked for 15 minutes (the same limit applies to sign-ups per IP). Only request lines are logged; passwords and tokens never are.

## Operations

- Update: `docker compose up -d --build`
- Logs: `docker compose logs -f sync` (request lines only; bodies and tokens are never logged)
- Back up the database: `docker compose cp sync:/data/little-often.db ./little-often.db`

## Database on a NAS

By default the database is in the Docker volume `sync-data`. To keep it on a NAS share mounted on the host instead (for example NFS at `/mnt/databases`), set this in `.env`:

```sh
DATA_DIR=/mnt/databases/little-often   # host folder for little-often.db
DATA_USER=1000:100                     # uid:gid that may write there; NAS shares often ignore group membership
DB_JOURNAL_MODE=DELETE                 # WAL isn't safe on network shares
REQUIRE_EXISTING_DB=true               # if the share isn't mounted, don't start with an empty database
```

To move an existing database there: stop the server (`docker compose stop sync`), copy `/data/little-often.db` out of the container (`docker compose cp sync:/data/little-often.db .`, after switching it to `DELETE` mode so no `-wal` file is left), put it in `DATA_DIR` writable by `DATA_USER`, then `docker compose up -d`. With `REQUIRE_EXISTING_DB=true`, the server keeps restarting until the file is there, so an unmounted share can't silently start a blank database.

## API

All JSON. Authenticated endpoints need `Authorization: Bearer <token>`, where the token comes from sign-up or login.

- `POST /v1/signup` and `POST /v1/login` with `{username, password}` → `{username, token}`
- `POST /v1/logout` → revokes this token
- `GET /v1/journal` → `{revision, data}`
- `PUT /v1/journal` with `{baseRevision, data}` → `200 {revision}`, or `409 {revision, data}` when `baseRevision` is stale (the app merges and retries)
- `GET /v1/shared?day=<days since 1970-01-01>&period=month|all` → shared goals with today's count and the leaderboard of every account
- `POST /v1/shared/<goal>/entries` with `{day}` → `{id, today}`, or `409` at the daily maximum
- `DELETE /v1/shared/<goal>/entries/<id>` → undo one of your own entries
- `GET /healthz` → `ok` (no auth)

For corrections, POST both `today` (local epoch day within one day of the server date) and `day` (zero through `today`). Legacy requests with only `day` still log for the device’s current date. Shared goals are defined in `SHARED_GOALS` in `sync/app.py`. Their title, description, button text (`action`), `unit`, scoring and `monthlyTarget` (the points per month the Progress page measures pace against) can be changed there without an app update; keep the `id`, which existing entries refer to. "Talked with a stranger" scores 1 point per conversation, without a daily limit. Updated clients honor `unlimited: true`. Keep `maxPerDay: 3` for older clients that draw one dot per allowed entry and enforce their own cap.
