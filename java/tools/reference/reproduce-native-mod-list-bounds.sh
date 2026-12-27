#!/usr/bin/env bash
# usage: bash reproduce-native-mod-list-bounds.sh <pinned source checkout> <calx executable>
# Native source decoder and About state, without building the game server.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
(
cd "$repo"
sha256sum -c --status <<'HASHES'
06895bfe28e4646c712c1878abcc4bd26bdc5b38447c5cf546dbbfc98fe24edb  src/protocol/common.calx
803b0632c36b1830f5b23d0101606e224082295fe489949fbb2305e59e69ae45  src/server/client_debug_info.calx
7edb7f708b6e048d1481aeae8e153068537592d7e3bad5b2e083b88fe0e11260  src/protocol/wire.calx
c632a0ded00ac6a05f0bf08fba05ab854b39c4ed879c1bfd853cede279c75a6a  src/resources/identifier.calx
4b2be7f7c0d455092e5e8843ddd3b1538463a18f4a430e9e3427875dd52bd5a5  src/protocol/codegen.calx
630d687654936b88546af803b3e13bfbd98401a6fa21b99fabaa93529afc467c  src/protocol/ids.calx
af7f9cab9843fad448965500b4cb3f2a363a3fe9aebba48e96add027b2be4d90  src/protocol/state.calx
HASHES
)
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/{protocol,resources,server}}
for f in protocol/{codegen,ids,state}.calx resources/identifier.calx server/client_debug_info.calx; do
    cp "$repo/src/$f" "$work/src/$f"
done
wire="$repo/src/protocol/wire.calx"; common="$repo/src/protocol/common.calx"
extract_wire(){ sed -n "$1" "$wire"; }
{
cat <<'CALX'
module protocol.wire
import protocol.state.{State}
import resources.identifier.{Identifier}
import std.text.utf8.{decode_lossy}
extern "C" fn memcpy(to: *u8, from: *const u8, n: usize) -> *u8
CALX
extract_wire '/^pub struct DecodeError {/,/^}$/p; /^pub interface Wire {/,/^}$/p; /^pub interface Packet {/,/^}$/p; /^pub const MAX_STRING:/p; /^fn bad(/,/^}$/p; /^pub fn write_packet</,/^}$/p; /^impl Wire for Identifier {/,/^}$/p; /^pub fn read_identifier(/,/^}$/p'
extract_wire '/^pub struct Reader {/,/^}$/p'
echo 'impl Reader {'
# The precise reader methods used by these fields, not a new implementation.
sed -n '/^impl Reader {/,/^}$/p' "$wire" |
sed -n '/^    pub fn new(/,/^    }$/p; /^    pub fn left(/,/^    }$/p; /^    fn need(/,/^    }$/p; /^    pub fn u8(/,/^    }$/p; /^    pub fn varint(/,/^    }$/p; /^    pub fn position(/,/^    }$/p; /^    pub fn rewind(/,/^    }$/p; /^    pub fn string(/,/^    }$/p; /^    pub fn rest_at_most(/,/^    }$/p; /^    pub fn bytes(/,/^    }$/p; /^    pub fn rest(/,/^    }$/p; /^    pub fn count(/,/^    }$/p; /^    fn take(/,/^    }$/p'
echo '}'
# Only unrelated optional text-filter field is omitted.
extract_wire '/^pub struct Writer {/,/^}$/p' | sed '/pub text_filter:/d'
echo 'impl Writer {'
sed -n '/^impl Writer {/,/^}$/p' "$wire" |
sed -n '/^    pub fn new(/,/^    }$/p; /^    pub fn reserve(/,/^    }$/p; /^    pub fn problem(/,/^    }$/p; /^    pub fn into_bytes(/,/^    }$/p; /^    pub fn u8(/,/^    }$/p; /^    pub fn varint(/,/^    }$/p; /^    pub fn string(/,/^    }$/p; /^    fn raw_str_bytes(/,/^    }$/p; /^    pub fn raw(/,/^    }$/p; /^    pub fn count(/,/^    }$/p; /^    pub fn count_at_most(/,/^    }$/p; /^    pub fn refuse(/,/^    }$/p'
echo '}'
} > "$work/src/protocol/wire.calx"
{
cat <<'CALX'
module protocol.common
import protocol.codegen.{packet_id, wire}
import protocol.state.{Bound}
import protocol.wire.{Reader, Writer, DecodeError, Wire, read_identifier}
import resources.identifier.{Identifier}
CALX
sed -n '/^@packet_id(Bound.Serverbound, "custom_payload")$/p; /^pub struct ServerboundCustomPayload {$/,/^}$/p; /^impl Wire for ServerboundCustomPayload {$/,/^}$/p' "$common"
sed -n '/^pub struct ModProperty {/,/^}$/p; /^impl Wire for ModProperty {/,/^}$/p; /^struct ModEntryFields {/,/^}$/p; /^pub struct ModEntry {/,/^}$/p; /^impl Wire for ModEntry {/,/^}$/p; /^pub struct ModListPayload {/,/^}$/p' "$common" |
sed '/^struct ModEntryFields {/i @wire' | sed '/^pub struct ModListPayload {/i @wire'
} > "$work/src/protocol/common.calx"
cp "$repo/java/tools/reference/native_mod_list_bounds_fixture.calx" "$work/src/native_mod_list_bounds_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --release src/native_mod_list_bounds_fixture.calx -o "$work/native-mod-list" >/dev/null
"$work/native-mod-list"
