#!/usr/bin/env bash
# Saves a copy of an Xtream provider's lists and guide, to test the app with real data.
#
# The server, user name and password come from .env in the repository's root folder. Git ignores that file. If a
# value is not there, the script asks for it and adds it to .env.
#
# The files go to provider-snapshots/<date and time>/, and the script puts them in one .zip file next to that
# folder. Git ignores provider-snapshots/. Each file name ends with the date and time, so that two copies are easy to
# tell apart. No file contains the password.
#
# Usage: tools/provider-snapshot.sh
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
env_file="$root/.env"
out_root="$root/provider-snapshots"

if [[ -f "$env_file" ]]; then
    set -a
    # shellcheck disable=SC1090
    . "$env_file"
    set +a
fi

# Asks for the variable $1 with the text $2 if it has no value, and adds it to .env. With $3 = secret, the answer
# does not show on the screen.
ask() {
    local name=$1 text=$2 secret=${3:-} value
    if [[ -n "${!name:-}" ]]; then return; fi
    if [[ $secret == secret ]]; then
        read -r -s -p "$text: " value
        echo
    else
        read -r -p "$text: " value
    fi
    if [[ -z $value ]]; then
        echo "No value for $name." >&2
        exit 1
    fi
    printf -v "$name" '%s' "$value"
    printf '%s=%q\n' "$name" "$value" >>"$env_file"
}

touch "$env_file"
chmod 600 "$env_file"
ask PROVIDER_SERVER "Server address (for example http://example.com:8080)"
ask PROVIDER_USERNAME "User name"
ask PROVIDER_PASSWORD "Password" secret

# The address alone: an address without a scheme gets http://. A path or a slash at the end is removed.
server=${PROVIDER_SERVER%/}
server=${server%/player_api.php}
[[ $server == *://* ]] || server="http://$server"

# The app's own User-Agent: some providers send other data to other apps, or refuse them.
version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$root/app/build.gradle.kts")
user_agent="MyTVPlayer/$version (+https://github.com/biskyt/MyTVPlayer)"

stamp=$(date +%Y-%m-%d-%H%M%S)
dir="$out_root/$stamp"
mkdir -p "$dir"

# Puts $1 in quotes for a curl config file.
quoted() {
    local s=${1//\\/\\\\}
    printf '"%s"' "${s//\"/\\\"}"
}

# Downloads $2 (a path on the server) with the parameters $3... to the file $1. curl reads the address and the login
# from its standard input, so that the password is not in the list of running processes.
fetch() {
    local file=$1 path=$2 param
    shift 2
    {
        echo "url = $(quoted "$server/$path")"
        echo "data-urlencode = $(quoted "username=$PROVIDER_USERNAME")"
        echo "data-urlencode = $(quoted "password=$PROVIDER_PASSWORD")"
        for param in "$@"; do echo "data-urlencode = $(quoted "$param")"; done
    } | curl --config - --get --fail --silent --show-error --compressed --retry 3 \
        --user-agent "$user_agent" --output "$dir/$file"
    printf '%-40s %12s bytes\n' "$file" "$(wc -c <"$dir/$file" | tr -d ' ')"
    # A list that is not JSON, or an empty one, usually means a wrong login.
    if [[ $file == *.json ]] && { [[ ! $(head -c 1 "$dir/$file") =~ [\[{] ]] || [[ $(head -c 2 "$dir/$file") == "[]" ]]; }; then
        echo "Check $file: it is empty or not a list. Is the login correct?" >&2
    fi
}

echo "Saving to $dir"
fetch "live-categories-$stamp.json" player_api.php action=get_live_categories
fetch "live-$stamp.json" player_api.php action=get_live_streams
fetch "film-categories-$stamp.json" player_api.php action=get_vod_categories
fetch "films-$stamp.json" player_api.php action=get_vod_streams
fetch "series-categories-$stamp.json" player_api.php action=get_series_categories
fetch "series-$stamp.json" player_api.php action=get_series
fetch "guide-$stamp.xml" xmltv.php

if command -v zip >/dev/null; then
    (cd "$out_root" && zip -qr "provider-$stamp.zip" "$stamp")
    echo "Saved $out_root/provider-$stamp.zip"
else
    tar -czf "$out_root/provider-$stamp.tar.gz" -C "$out_root" "$stamp"
    echo "zip is not installed: saved $out_root/provider-$stamp.tar.gz"
fi
