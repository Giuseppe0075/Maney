# Running Maney on a home server

A Debian 13 machine (an old laptop works well) runs Maney in Docker, reachable only from your devices through
Tailscale. Every merge on `main` that passes CI is deployed by the server itself within about 5 minutes.

## 1. Prepare the machine (once)

1. Install Debian 13 with only **SSH server** and **standard system utilities** (no desktop).
2. From your computer, copy your SSH key: `ssh-copy-id you@<server-ip>`.
3. On the server:

   ```bash
   sudo apt install -y git
   git clone https://github.com/Giuseppe0075/Maney.git ~/Maney
   sudo ~/Maney/deploy/setup-server.sh
   sudo tailscale up --operator=$USER
   sudo reboot
   ```

`setup-server.sh` installs Docker and Tailscale and turns on automatic security updates (reboots stay manual).
It keeps the laptop running with the lid closed, turns Wi-Fi power saving off and limits the battery charge when
the laptop supports it. It allows SSH logins by key only, and installs the nightly backup and the deploy timer.
You can run it again at any time.

In the Tailscale admin console, under **DNS**, turn on MagicDNS and **HTTPS certificates**.

## 2. First start

Fresh install:

```bash
cd ~/Maney
cp .env.example .env    # fill in DB_PASSWORD (openssl rand -base64 32) and the registration emails
docker compose up -d --build
tailscale serve --bg 8080
```

To move existing data from another machine instead, dump it there:

```bash
docker exec maney-db-1 sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > maney.dump
scp maney.dump .env you@<server>:Maney/
```

Then restore it on the server before the app starts for the first time:

```bash
cd ~/Maney
docker compose up -d --wait db
docker exec -i maney-db-1 sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner' < maney.dump
docker compose up -d --build
tailscale serve --bg 8080
rm maney.dump
```

Open `https://<server-name>.<your-tailnet>.ts.net` from any device logged into Tailscale.

## 3. Automatic deploys

`maney-deploy.timer` runs `deploy/maney-deploy.sh` every 5 minutes. When `origin/main` has a new commit and
the **CI** workflow passed on it, the script:

1. backs up the database (`pre-deploy`),
2. fast-forwards the checkout,
3. runs `docker compose up -d --build`,
4. waits for the app's health check.

GitHub never connects to the server: there are no deploy secrets and nothing is exposed. The script only updates a
Maney that is already running, so the first start stays manual. A commit whose CI failed is never deployed. It
also never rolls back on its own, because a new Flyway migration may already have run. If a deploy leaves the app
unhealthy, restore the `pre-deploy` dump or merge a fix.

```bash
journalctl -u maney-deploy -f              # follow deploys
sudo systemctl start maney-deploy          # check now instead of waiting
systemctl list-timers 'maney-*'            # next runs
```

## 4. Backups

`maney-backup.timer` dumps the database every night at 03:30 into `/var/backups/maney`. Nightly dumps are kept
for 30 days and the last 10 `pre-deploy` dumps are kept too. Run `deploy/maney-backup.sh` for one now.

These dumps live on the same disk. To copy each one elsewhere, make `~/.config/maney/offsite-backup` an
executable script: it is called with the new file's path after every backup.

Restore a dump (this replaces the current data):

```bash
docker exec -i maney-db-1 sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists --no-owner' < /var/backups/maney/FILE.dump
```

## Reboots

With an encrypted disk, the laptop stops at the passphrase prompt after every reboot. The battery covers short
power cuts. After kernel updates, reboot when convenient (`sudo reboot`) and type the passphrase on the laptop.
