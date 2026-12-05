#!/usr/bin/env bash
# Expose the local backend to GitHub through a temporary Cloudflare tunnel and point the
# repository's CloudFlow webhook at it. Quick-tunnel URLs change on every start, so run this
# before each demo session. Stop it with Ctrl+C.
#
#   infrastructure/scripts/webhook-tunnel.sh owner/repo [owner/repo ...]
#
# Needs: cloudflared, gh (signed in), and CLOUDFLOW_GITHUB_WEBHOOK_SECRET in infrastructure/.env.
set -euo pipefail

[[ $# -ge 1 ]] || { echo "usage: $0 owner/repo [owner/repo ...]" >&2; exit 2; }

here="$(cd "$(dirname "$0")/.." && pwd)"
env_file="$here/.env"
secret="$(grep -E '^CLOUDFLOW_GITHUB_WEBHOOK_SECRET=' "$env_file" | cut -d= -f2-)"
[[ -n "$secret" ]] || { echo "Set CLOUDFLOW_GITHUB_WEBHOOK_SECRET in $env_file first" >&2; exit 1; }
backend_port="$(grep -E '^BACKEND_PORT=' "$env_file" | cut -d= -f2- || true)"
backend_port="${backend_port:-8080}"

log="$(mktemp -t cloudflow-tunnel)"
cloudflared tunnel --no-autoupdate --url "http://localhost:${backend_port}" >"$log" 2>&1 &
tunnel_pid=$!
trap 'kill "$tunnel_pid" 2>/dev/null; rm -f "$log"' EXIT

url=""
for _ in $(seq 1 30); do
  url="$(grep -oE 'https://[a-z0-9-]+\.trycloudflare\.com' "$log" | head -1 || true)"
  [[ -n "$url" ]] && break
  sleep 1
done
[[ -n "$url" ]] || { echo "cloudflared did not report a URL:" >&2; cat "$log" >&2; exit 1; }
hook_url="$url/api/v1/webhooks/github"
echo "Tunnel: $url"

for repo in "$@"; do
  # Reuse the hook that already points at a CloudFlow webhook path, or create one.
  hook_id="$(gh api "repos/$repo/hooks" --jq \
    '[.[] | select(.config.url | test("/api/v1/webhooks/github$"))][0].id // empty')"
  args=(-F active=true -f 'events[]=pull_request' -f 'events[]=workflow_run' -f 'events[]=workflow_job'
        -f "config[url]=$hook_url" -f 'config[content_type]=json' -f "config[secret]=$secret")
  if [[ -n "$hook_id" ]]; then
    gh api -X PATCH "repos/$repo/hooks/$hook_id" "${args[@]}" --silent
    echo "Updated webhook $hook_id on $repo"
  else
    hook_id="$(gh api -X POST "repos/$repo/hooks" -f name=web "${args[@]}" --jq .id)"
    echo "Created webhook $hook_id on $repo"
  fi
  gh api -X POST "repos/$repo/hooks/$hook_id/pings" --silent || true
done

echo "Webhooks now deliver to $hook_url. Press Ctrl+C to stop the tunnel."
wait "$tunnel_pid"
