#!/usr/bin/env bash
# Step 1 (end) of deploy/vps/README.md: SSH by key only. Run it ONLY after checking that your key login works.
# Rescue if locked out: OVHcloud control panel → VPS → KVM console.
set -euo pipefail

if [ ! -s /home/ubuntu/.ssh/authorized_keys ]; then
  echo "refused: /home/ubuntu/.ssh/authorized_keys is empty, you would lock yourself out" >&2
  exit 1
fi
cat > /etc/ssh/sshd_config.d/00-cartati.conf <<'EOF'
# CARTATI: keys only (deploy/vps/README.md, step 1)
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
EOF
sshd -t
systemctl reload ssh
sshd -T | grep -E '^(passwordauthentication|kbdinteractiveauthentication|permitrootlogin) '
