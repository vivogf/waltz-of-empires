#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ $# -ne 2 || ! -d "$1" || -e "$2" ]]; then
    printf 'Usage: %s <private Android raw assets directory> <new output directory>\n' "$0" >&2
    exit 2
fi
command -v ffmpeg >/dev/null || { printf 'FFmpeg is required for the private audio pack.\n' >&2; exit 1; }

raw="$1"
output="$2"
tracks=()
for ((index = 0; index <= 4; index++)); do
    printf -v track 'waltz_ambient_%02d' "$index"
    tracks+=("$track")
done
tracks+=(waltz_gong cue_build cue_battle cue_victory cue_defeat)

for track in "${tracks[@]}"; do
    if [[ ! -s "$raw/$track.ogg" ]]; then
        printf 'Missing private audio asset %s.ogg.\n' "$track" >&2
        exit 1
    fi
done

mkdir -m 700 "$output"
for track in "${tracks[@]}"; do
    volume=0.40
    case "$track" in
        cue_victory|cue_defeat) volume=0.28 ;;
    esac
    ffmpeg -nostdin -hide_banner -loglevel error -i "$raw/$track.ogg" \
        -map 0:a:0 -map_metadata -1 -af "volume=$volume" -c:a pcm_s16le -ar 24000 -ac 2 -threads 1 \
        "$output/$track.wav"
done
printf 'Private soundtrack test. Distribution rights are pending.\n' > "$output/PRIVATE-TEST.txt"
