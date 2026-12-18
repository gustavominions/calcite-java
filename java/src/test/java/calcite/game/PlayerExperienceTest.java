package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PlayRespawnPackets;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

public final class PlayerExperienceTest {
    public static void main(String[] args) throws Exception {
        int costs = 0, points = 0, levels = 0;
        try(var fixture = PlayerExperienceTest.class.getResourceAsStream("player-experience-native-26.4.1.tsv")) {
            if(fixture == null) throw new AssertionError("missing original experience fixture");
            for(String row : new String(fixture.readAllBytes(),StandardCharsets.UTF_8).lines().toList()) {
                String[] f = row.split("\t");
                if(f[0].equals("cost")) {
                    equal(integer(f[2]),PlayerStatus.experienceToNextLevel(integer(f[1])),row);
                    costs++;
                    continue;
                }

                int initialLevel = integer(f[1]), initialTotal = integer(f[3]), seed = 525;
                float initialProgress = Float.intBitsToFloat(bits(f[2]));
                var original = new CompoundTag(Map.of("Score",new IntTag(integer(f[4])),"XpSeed",new IntTag(seed),
                        "XpP",new FloatTag(initialProgress),"XpTotal",new IntTag(initialTotal),
                        "XpLevel",new IntTag(initialLevel),"Extra",new StringTag("retained")));
                var status = PlayerStatus.read(original,20F);
                var initial = new PlayRespawnPackets.Experience(initialProgress,initialLevel,initialTotal);
                equal(initial,status.pollExperience().orElseThrow(),row);
                equal(true,status.pollExperience().isEmpty(),row);

                switch(f[0]) {
                    case "points" -> { status.giveExperiencePoints(integer(f[5])); points++; }
                    case "levels" -> { status.giveExperienceLevels(integer(f[5])); levels++; }
                    default -> throw new AssertionError(row);
                }

                var xp = status.experience();
                equal(integer(f[6]),xp.level(),row);
                equal(bits(f[7]),Float.floatToRawIntBits(xp.progress()),row);
                equal(integer(f[8]),xp.total(),row);
                equal(integer(f[9]),status.score(),row);
                var update = status.pollExperience();
                equal(Boolean.parseBoolean(f[10]),update.isPresent(),row);
                if(update.isPresent()) {
                    equal(xp,PlayRespawnPackets.readExperience(PlayRespawnPackets.writeExperience(update.orElseThrow())),row);
                    equal(true,status.pollExperience().isEmpty(),row);
                }

                var encoded = (CompoundTag) NbtCodec.readNetwork(
                        new PacketReader(NbtCodec.writeNetwork(status.write(original))),NbtCodec.DEFAULT_LIMITS);
                var reloaded = PlayerStatus.read(encoded,20F);
                equal(xp,reloaded.experience(),row);
                equal(status.score(),reloaded.score(),row);
                equal(seed,reloaded.xpSeed(),row);
                equal(original.children().get("Extra"),encoded.children().get("Extra"),row);
            }
        }
        equal(11,costs,"level thresholds");
        equal(12,points,"point grants");
        equal(7,levels,"level grants");
        System.out.println("Player experience: original level costs, point and level changes, exact float bits, update decisions, and saved fields.");
    }

    private static int integer(String text) { return Integer.parseInt(text); }
    private static int bits(String text) { return Integer.parseUnsignedInt(text); }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
