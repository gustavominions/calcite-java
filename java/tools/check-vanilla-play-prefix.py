#!/usr/bin/env python3
"""Check the Java-emitted 26.4.1 join prefix with Mojang's codecs locally; no downloads or services."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

UPSTREAM = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
BUNDLE_SHA256 = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try (var d = new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for (byte[] p : PlayJoinPacketsTest.fixture().encode()) {
                d.writeByte(4); d.writeInt(p.length); d.write(p);
            }
        }
    }
}
"""

BOOTSTRAP_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var packets = PlayJoinBootstrapTest.supplemental();
        try (var d = new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(int i=0;i<packets.size();i++) write(d,i<12?0:1,packets.get(i));
            write(d,0,PlayRecipePackets.writeUpdate(PlayJoinBootstrapTest.fixtureNonemptyUpdate()));
        }
    }
    private static void write(DataOutputStream d,int direction,byte[] p) throws Exception {
        d.writeByte(direction); d.writeInt(p.length); d.write(p);
    }
}
"""

TAIL_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var profile = PlayLevelInfoPacketsTest.profile();
        var packets = new ArrayList<>(PlayLevelInfoPacketsTest.tail(profile).encode(profile));
        var change = new PlayPlayerListPacket.Entry(profile.id(),"",List.of(),Optional.empty(),
                PlayJoinPackets.GameMode.SURVIVAL,false,450,Optional.empty(),0,false);
        packets.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(PlayPlayerListPacket.LATENCY,List.of(change))));
        packets.add(PlayPlayerListPacket.writeRemove(List.of(profile.id())));
        try(var d=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(byte[] p:packets) { d.writeByte(4); d.writeInt(p.length); d.write(p); }
        }
    }
}
"""

CHAT_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var packets = PlayChatPacketsTest.emitFixture();
        try (var d = new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(int i=0;i<packets.size();i++) {
                byte[] p=packets.get(i);
                d.writeByte(i<5?1:0); d.writeInt(p.length); d.write(p);
            }
        }
    }
}
"""

REGISTRY_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var snapshot = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        try (var d = new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            write(d,snapshot.offerPacket());
            var compact=snapshot.compactPackets();
            var full=snapshot.fullPackets();
            for(int i=0;i<compact.size();i++) {
                write(d,compact.get(i));
                write(d,full.get(i));
            }
            write(d,snapshot.tagPacket());
        }
    }
    private static void write(DataOutputStream d,byte[] body) throws IOException {
        d.writeByte(3); d.writeInt(body.length); d.write(body);
    }
}
"""

PINNED_PLAY_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var snapshot = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        try(var d=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(byte[] b:PinnedPlayMetadataTest.javaBodies(snapshot)) {
                d.writeByte(4); d.writeInt(b.length); d.write(b);
            }
        }
    }
}
"""

ENTITY_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(byte[] b:PlayEntityPacketsTest.emitFixture()) {
                out.writeByte(4); out.writeInt(b.length); out.write(b);
            }
        }
    }
}
"""


ORB_VIEW_EMITTER = """package calcite.wire;
import calcite.runtime.ExperienceOrbTrackingTest;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(byte[] b:ExperienceOrbTrackingTest.emitFixture()) {
                out.writeByte(4); out.writeInt(b.length); out.write(b);
            }
        }
    }
}
"""


RESPAWN_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            var valid=PlayRespawnPacketsTest.fixture();
            for(int i=0;i<valid.size();i++) write(out,i<PlayRespawnPacketsTest.CLIENTBOUND_COUNT?0:1,valid.get(i));
            for(var bad:PlayRespawnPacketsTest.invalidCommands()) write(out,2,bad);
        }
    }
    private static void write(DataOutputStream out,int direction,byte[] packet)throws IOException{
        out.writeByte(direction);out.writeInt(packet.length);out.write(packet);
    }
}
"""


DIMENSION_TRAVEL_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        var snapshot=PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(var packet:PlayDimensionTransitionTest.fixture(snapshot)) {
                out.writeByte(4);out.writeInt(packet.length);out.write(packet);
            }
        }
    }
}
"""


WAYPOINT_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(var packet:PlayWaypointPacketsTest.fixture()) {
                out.writeByte(4);out.writeInt(packet.length);out.write(packet);
            }
        }
    }
}
"""


BOSS_EMITTER = """package calcite.wire;
import java.io.*;
import java.nio.file.*;
public final class EmitPlayPrefix {
    public static void main(String[] args) throws Exception {
        try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for(var packet:PlayBossEventPacketsTest.fixture()) {
                out.writeByte(4);out.writeInt(packet.length);out.write(packet);
            }
        }
    }
}
"""


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", required=True, type=Path, help="clean pinned ellipog/calcite Git checkout")
    p.add_argument("--bundle", required=True, type=Path, help="local official Mojang server bundle, version 26.4.1")
    p.add_argument("--jdk25", required=True, type=Path, help="JDK 25 home")
    choice = p.add_mutually_exclusive_group()
    choice.add_argument("--bootstrap", action="store_true", help="check 21 additional clientbound and serverbound fixtures")
    choice.add_argument("--tail", action="store_true", help="check 13 Java-emitted level and tab-list fixtures")
    choice.add_argument("--chat", action="store_true", help="check the seven synthetic signed-chat fixtures")
    choice.add_argument("--registries", type=Path, help="locally generated pinned registry-wire-779.bin")
    choice.add_argument("--pinned-play", type=Path, help="check the actual-registry clean Play metadata fixture")
    choice.add_argument("--entities", action="store_true", help="check the post-join entity tracking fixture")
    choice.add_argument("--orb-view", action="store_true", help="check the bounded XP orb tracking transcript")
    choice.add_argument("--respawn", action="store_true", help="check respawn, vitals and client controls")
    choice.add_argument("--dimension-travel", type=Path, help="check ordinary dimension travel with a pinned registry snapshot")
    choice.add_argument("--waypoint", action="store_true", help="check the Calcite UUID-backed locator-bar variant fixtures")
    choice.add_argument("--boss-events", action="store_true", help="check all six clientbound boss-event variants")
    p.add_argument("--ecj", type=Path, help="local Eclipse Java compiler when --jdk25 points to a JRE")
    p.add_argument("--build", type=Path, default=Path(__file__).resolve().parents[1] / "target/jdk-build",
                   help="directory with classes and test-classes after ./build.sh test")
    a = p.parse_args()
    source, jdk, build = a.upstream.resolve(), a.jdk25.resolve() / "bin", a.build.resolve()
    check = lambda *args, **kw: subprocess.run(args, check=True, **kw)
    compile_java = [jdk/"javac"] if a.ecj is None else [jdk/"java","-jar",a.ecj.resolve(),"-21"]
    rev = check("git", "-C", source, "rev-parse", "HEAD", capture_output=True, text=True).stdout.strip()
    if rev != UPSTREAM:
        p.error("unexpected upstream revision")
    prefix = "oracle/vanilla-adapter/src"
    status = check("git", "-C", source, "status", "--porcelain", "--untracked-files=all", "--", prefix,
                   capture_output=True, text=True).stdout
    if status:
        p.error("the reference adapter source must be clean")
    with a.bundle.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BUNDLE_SHA256:
            p.error("unexpected vanilla bundle SHA-256")
    # Only known bundle bytes are extracted; the JARs and server data stay in a temporary directory.
    with tempfile.TemporaryDirectory(prefix="calcite-play-oracle-") as work:
        tmp = Path(work)
        jars = tmp / "jars"; jars.mkdir()
        out = tmp / "classes"; out.mkdir()
        with zipfile.ZipFile(a.bundle) as bundle:
            for entry in bundle.namelist():
                if entry.startswith(("META-INF/libraries/", "META-INF/versions/")) and entry.endswith(".jar"):
                    with (jars / Path(entry).name).open("xb") as jar:
                        jar.write(bundle.read(entry))
        emit = tmp / "EmitPlayPrefix.java"
        mode = (BOOTSTRAP_EMITTER if a.bootstrap else TAIL_EMITTER if a.tail else CHAT_EMITTER if a.chat
                else REGISTRY_EMITTER if a.registries else PINNED_PLAY_EMITTER if a.pinned_play else ENTITY_EMITTER if a.entities
                else ORB_VIEW_EMITTER if a.orb_view else RESPAWN_EMITTER if a.respawn
                else DIMENSION_TRAVEL_EMITTER if a.dimension_travel else WAYPOINT_EMITTER if a.waypoint
                else BOSS_EMITTER if a.boss_events else EMITTER)
        emit.write_text(mode, encoding="utf-8")
        local = os.pathsep.join(map(str, [out, build/"classes", build/"test-classes"]))
        check(*compile_java, "-proc:none", "-cp", local, "-d", out, emit, cwd=tmp)
        data = tmp / "java-prefix.bin"
        registry_snapshot = a.registries or a.pinned_play or a.dimension_travel
        check(jdk/"java", "-cp", local, "calcite.wire.EmitPlayPrefix", data,
              *([registry_snapshot.resolve()] if registry_snapshot else []), cwd=tmp)
        vanilla = os.pathsep.join(map(str, [out, *sorted(jars.glob("*.jar"))]))
        ref = source / prefix
        dual = a.bootstrap or a.chat
        probe = ("RespawnCodecOracle" if a.respawn else "BossEventCodecOracle" if a.boss_events
                 else "BootstrapCodecCheck" if dual else "PacketCheck")
        adapter_files = [ref/"calcite/rig/vanilla"/(name+".java") for name in
                         ["RegistriesProbe", "Probe", "Result", "Args", "CaseError"]]
        probe_src = (Path(__file__).resolve().parent/"reference"/(probe+".java")
                     if dual or a.respawn or a.boss_events else ref/"calcite/rig/vanilla/PacketCheck.java")
        extra = [Path(__file__).resolve().parent/"reference/RegistrySnapshotCheck.java"] if a.registries else []
        check(*compile_java, "-proc:none", "-cp", vanilla, "-d", out, *adapter_files, probe_src, *extra, cwd=tmp)
        check(jdk/"java", "-Xmx768m", "-cp", vanilla, "calcite.rig.vanilla."+probe, data, *(["chat"] if a.chat else []), cwd=tmp)
        if a.registries:
            check(jdk/"java", "-Xmx768m", "-cp", vanilla, "calcite.rig.vanilla.RegistrySnapshotCheck", data, cwd=tmp)
        if a.entities:
            velocity_probe = Path(__file__).resolve().parent/"reference/EntityVelocityOracle.java"
            entity_cp = os.pathsep.join([vanilla,str(build/"classes")])
            check(*compile_java, "-proc:none", "-cp", entity_cp, "-d", out, velocity_probe, cwd=tmp)
            check(jdk/"java", "-Xmx768m", "-cp", entity_cp, "calcite.rig.vanilla.EntityVelocityOracle", cwd=tmp)

        if a.orb_view:
            orb_cp = os.pathsep.join([vanilla,str(build/"classes")])
            orb_probe = Path(__file__).resolve().parent/"reference/OrbViewOracle.java"
            check(*compile_java, "-proc:none", "-cp", orb_cp, "-d", out, orb_probe, cwd=tmp)
            check(jdk/"java", "-Xmx768m", "-cp", orb_cp, "calcite.rig.vanilla.OrbViewOracle", cwd=tmp)


if __name__ == "__main__":
    main()
