#!/usr/bin/env bash
# Usage: bash reproduce-stock-sleep-weather.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
fixture=$(realpath "$(dirname "$0")/stock_sleep_weather_fixture.calx")
rev=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
# A shallow Java mirror can lack the native commit object. Its native source
# blobs must match the exact GitHub API blob identities at this revision.
if ! git -C "$repo" cat-file -e "$rev^{commit}" 2>/dev/null; then rev=HEAD; fi
for row in \
  'src/random/source.calx f166d18ecc8dd870989c4621b36e710b85d4f76a' \
  'src/random/legacy.calx 955a36745df75a7a739bd9e67b7c15d5ac3dbea6' \
  'src/random/taped.calx f3a2cb3670b9460d4d1513b3a45f497d4a0e7025' \
  'src/world/weather.calx 51d3729da3dcc9cd2a6167e5d2e849d15498f80b' \
  'src/java/text.calx 2c0c02702724d8e5c98379453c9adc08fb4be1e4'
do
  read -r path sha <<< "$row"
  [[ "$(git -C "$repo" rev-parse "$rev:$path")" == "$sha" ]]
done
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/random,src/java}
# Keep the native RNG source, and the exact Weather types + method bodies.
# No NBT dependency needed for this weather-turn witness.
for file in source legacy taped; do
  git -C "$repo" show "$rev:src/random/$file.calx" > "$work/src/random/$file.calx"
done
git -C "$repo" show "$rev:src/java/text.calx" > "$work/src/java/text.calx"
extract(){ git -C "$repo" show "$rev:src/world/weather.calx" | sed -n "$1"; }
{
  echo 'module weather_slice'
  echo 'import random.source.{RandomSource}'
  extract '/^pub const RAIN_DELAY_MIN:/,/^pub const THUNDER_LEVEL_CHANGE:/p; /^pub struct Weather {/ ,/^}/p; /^pub struct WeatherEvent {/ ,/^}/p; /^pub struct WeatherLevels {/ ,/^}/p'
  echo 'impl Weather {'
  extract '/^    pub fn reset(mut self)/,/^    }/p; /^    pub fn advance_cycle</,/^    }/p; /^    pub fn set_parameters(/,/^    }/p'
  echo '}'
  extract '/^impl WeatherLevels {/,/^}/p; /^pub fn advance</,/^}/p; /^pub fn between</,/^}/p; /^fn lerp1(/,/^}/p; /^fn clamp01(/,/^}/p'
} > "$work/src/weather_slice.calx"
cp "$fixture" "$work/src/stock_sleep_weather_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=16 TMPDIR="$work/tmp" CALX_JOBS=1
"$compiler" build src/stock_sleep_weather_fixture.calx -o fixture >&2
./fixture
