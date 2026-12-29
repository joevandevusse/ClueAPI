#!/bin/bash
# Makes ClueApi start when you log in to this Mac, and restart if it stops.
#
#   scripts/install-service.sh              # install, or update after changing the code
#   scripts/install-service.sh --uninstall  # stop it and remove it
#
# Uses DB_URL, DB_USER and DB_PASSWORD if they're set; otherwise the local
# "jeopardy" database as the current user, with no password.
set -euo pipefail

LABEL=org.clueapi
APP="$HOME/Library/Application Support/ClueApi"   # outside Documents, which macOS restricts
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/ClueApi.log"
DOMAIN="gui/$(id -u)"

stop() {
  launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
  for _ in $(seq 20); do
    launchctl print "$DOMAIN/$LABEL" >/dev/null 2>&1 || return 0
    sleep 0.5
  done
}

if [[ "${1:-}" == "--uninstall" ]]; then
  stop
  rm -f "$PLIST"
  rm -rf "$APP"
  echo "ClueApi no longer starts at login."
  exit 0
fi

cd "$(dirname "$0")/.."
echo "Building and testing…"
mkdir -p target
if ! mvn package dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/service-lib \
    > target/service-build.log 2>&1; then
  echo "The build failed. See $PWD/target/service-build.log" >&2
  exit 1
fi

stop
if lsof -nP -iTCP:7070 -sTCP:LISTEN >/dev/null; then
  echo "Port 7070 is in use: stop the ClueApi you started by hand (Ctrl+C), then run this again." >&2
  exit 1
fi

rm -rf "$APP"
mkdir -p "$APP/lib" "$(dirname "$PLIST")"
cp target/service-lib/*.jar target/ClueApi-*.jar "$APP/lib/"

JAVA="$(/usr/libexec/java_home -v 21+)/bin/java"
rm -f "$PLIST"
add() { /usr/libexec/PlistBuddy -c "Add $1" "$PLIST" >/dev/null; }
add ":Label string $LABEL"
add ":ProgramArguments array"
i=0
for arg in "$JAVA" -cp "$APP/lib/*" org.clueapi.ClueApi; do
  add ":ProgramArguments:$i string $arg"
  i=$((i + 1))
done
add ":EnvironmentVariables dict"
add ":EnvironmentVariables:DB_URL string ${DB_URL:-jdbc:postgresql://localhost:5432/jeopardy}"
add ":EnvironmentVariables:DB_USER string ${DB_USER:-$USER}"
add ":EnvironmentVariables:DB_PASSWORD string ${DB_PASSWORD:-unused}"
add ":RunAtLoad bool true"
add ":KeepAlive bool true"       # also covers Postgres not being up yet at login
add ":ThrottleInterval integer 15"
add ":StandardOutPath string $LOG"
add ":StandardErrorPath string $LOG"
chmod 600 "$PLIST"               # it holds the database password

launchctl bootstrap "$DOMAIN" "$PLIST"
echo "Starting… If Postgres.app asks whether to let java connect, click Allow."
for _ in $(seq 120); do
  if curl -sf http://localhost:7070/api/health >/dev/null; then
    echo "ClueApi is running and will start at login. Log: $LOG"
    exit 0
  fi
  sleep 0.5
done
echo "ClueApi hasn't started yet. Look for a Postgres.app permission dialog, then check $LOG" >&2
exit 1
