#!/usr/bin/env bash
# One-time setup of a Debian 13 machine (e.g. an old laptop at home) as the Maney server.
# Run it from your own user, inside the cloned repository:  sudo ./deploy/setup-server.sh
# Safe to run again. See deploy/README.md for the whole procedure.
set -euo pipefail

main() {
    [[ $EUID -eq 0 ]] || die "Run it with sudo."
    # shellcheck source=/dev/null
    . /etc/os-release
    [[ ${ID:-} == debian ]] || die "This script is for Debian (found ${ID:-unknown})."
    owner=${SUDO_USER:-}
    [[ -n $owner && $owner != root ]] || die "Run it with sudo from your own user, not as root."
    owner_home=$(getent passwd "$owner" | cut -d: -f6)
    repo_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
    codename=$VERSION_CODENAME

    step "Base packages"
    apt-get update
    apt-get install -y ca-certificates curl git jq iw unattended-upgrades apt-listchanges

    step "Docker (official repository)"
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL https://download.docker.com/linux/debian/gpg -o /etc/apt/keyrings/docker.asc
    chmod a+r /etc/apt/keyrings/docker.asc
    cat > /etc/apt/sources.list.d/docker.sources <<EOF
Types: deb
URIs: https://download.docker.com/linux/debian
Suites: $codename
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF

    step "Tailscale (official repository)"
    curl -fsSL "https://pkgs.tailscale.com/stable/debian/$codename.noarmor.gpg" \
        -o /usr/share/keyrings/tailscale-archive-keyring.gpg
    curl -fsSL "https://pkgs.tailscale.com/stable/debian/$codename.tailscale-keyring.list" \
        -o /etc/apt/sources.list.d/tailscale.list

    apt-get update
    apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin tailscale
    systemctl enable --now docker tailscaled
    # The deploy and backup jobs run as you and talk to Docker directly.
    usermod -aG docker "$owner"

    step "Automatic security updates (no automatic reboots)"
    cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
APT::Periodic::AutocleanInterval "7";
EOF
    # Debian security updates are on by default; also keep Docker and Tailscale current.
    # A reboot would stop at the disk passphrase, so reboots stay manual.
    cat > /etc/apt/apt.conf.d/52maney-unattended-upgrades <<'EOF'
Unattended-Upgrade::Origins-Pattern {
    "origin=Docker";
    "origin=Tailscale";
};
Unattended-Upgrade::Automatic-Reboot "false";
EOF

    step "Keep running with the lid closed, never sleep"
    mkdir -p /etc/systemd/logind.conf.d
    cat > /etc/systemd/logind.conf.d/maney-server.conf <<'EOF'
[Login]
HandleLidSwitch=ignore
HandleLidSwitchExternalPower=ignore
HandleLidSwitchDocked=ignore
HandleSuspendKey=ignore
HandleHibernateKey=ignore
IdleAction=ignore
EOF
    systemctl mask sleep.target suspend.target hibernate.target hybrid-sleep.target
    systemctl kill -s HUP systemd-logind || true
    # Turn the screen off after a minute of inactivity (it stays on with the lid ignored).
    mkdir -p /etc/default/grub.d
    # GRUB expands the variable itself, so it stays literal here.
    # shellcheck disable=SC2016
    echo 'GRUB_CMDLINE_LINUX_DEFAULT="$GRUB_CMDLINE_LINUX_DEFAULT consoleblank=60"' \
        > /etc/default/grub.d/maney-server.cfg
    update-grub

    step "Wi-Fi power saving off (it drops connections on some cards)"
    cat > /etc/systemd/system/wifi-powersave-off.service <<'EOF'
[Unit]
Description=Turn Wi-Fi power saving off
After=network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/bin/sh -c 'for i in /sys/class/net/*/wireless; do [ -e "$$i" ] || continue; n=$$(basename "$$(dirname "$$i")"); /usr/sbin/iw dev "$$n" set power_save off; done; exit 0'

[Install]
WantedBy=multi-user.target
EOF

    step "Battery charge limit (it is plugged in all the time)"
    cat > /etc/systemd/system/battery-charge-limit.service <<'EOF'
[Unit]
Description=Limit the battery charge (Lenovo conservation mode or charge threshold)

[Service]
Type=oneshot
ExecStart=/bin/sh -c 'for f in /sys/bus/platform/drivers/ideapad_acpi/*/conservation_mode; do [ -w "$$f" ] && echo 1 > "$$f"; done; for f in /sys/class/power_supply/BAT*/charge_control_end_threshold; do [ -w "$$f" ] && echo 80 > "$$f"; done; exit 0'

[Install]
WantedBy=multi-user.target
EOF
    systemctl daemon-reload
    systemctl enable --now wifi-powersave-off.service battery-charge-limit.service

    step "Nightly backup and automatic deploys"
    install -d -m 0700 -o "$owner" -g "$owner" /var/backups/maney
    cat > /etc/systemd/system/maney-backup.service <<EOF
[Unit]
Description=Back up the Maney database
After=docker.service
Requires=docker.service

[Service]
Type=oneshot
User=$owner
ExecStart=/usr/bin/bash $repo_dir/deploy/maney-backup.sh nightly
EOF
    cat > /etc/systemd/system/maney-backup.timer <<'EOF'
[Unit]
Description=Back up the Maney database every night

[Timer]
OnCalendar=*-*-* 03:30:00
Persistent=true

[Install]
WantedBy=timers.target
EOF
    cat > /etc/systemd/system/maney-deploy.service <<EOF
[Unit]
Description=Deploy Maney when main has a new commit that passed CI
After=docker.service network-online.target
Requires=docker.service
Wants=network-online.target

[Service]
Type=oneshot
User=$owner
WorkingDirectory=$repo_dir
ExecStart=/usr/bin/bash $repo_dir/deploy/maney-deploy.sh
TimeoutStartSec=45min
EOF
    cat > /etc/systemd/system/maney-deploy.timer <<'EOF'
[Unit]
Description=Check for a new Maney version every 5 minutes

[Timer]
OnBootSec=3min
OnUnitInactiveSec=5min

[Install]
WantedBy=timers.target
EOF
    systemctl daemon-reload
    systemctl enable --now maney-backup.timer maney-deploy.timer

    step "SSH: keys only"
    if [[ -s $owner_home/.ssh/authorized_keys ]]; then
        cat > /etc/ssh/sshd_config.d/maney-server.conf <<'EOF'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
EOF
        sshd -t && systemctl reload ssh
        echo "Password logins are now off: SSH only accepts your key."
    else
        echo "WARNING: $owner_home/.ssh/authorized_keys is empty, so password logins stay on."
        echo "Run ssh-copy-id from your computer, then run this script again."
    fi

    step "Done"
    cat <<EOF
Next:
  1. Join your tailnet:   sudo tailscale up --operator=$owner
     (open the link it prints and log in)
  2. Reboot once so every setting applies:   sudo reboot
  3. First start of Maney: see deploy/README.md. After that, every merge on main that passes CI
     is deployed within about 5 minutes. Follow it with:  journalctl -u maney-deploy -f
EOF
}

step() { printf '\n==> %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

main "$@"
