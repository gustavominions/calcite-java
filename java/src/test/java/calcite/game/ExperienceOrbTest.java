package calcite.game;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ExperienceOrbTest {
    public static void main(String[] args) throws IOException {
        creationAndLava();
        movementOracle();
        followedBody();
        noGravity();
        lifecycle();
    }

    private static void creationAndLava() {
        var orb = new ExperienceOrb(7, 148, new Vec3(.5, 2, .5), 3);
        equal(-4731420712261433922L, orb.uuid().getMostSignificantBits(), "seeded UUID MSB");
        equal(-9143664734749418238L, orb.uuid().getLeastSignificantBits(), "seeded UUID LSB");
        equal(1133460856, Float.floatToRawIntBits(orb.spin()), "seeded spin");
        equal(4563502396099755392L, bits(orb.velocity().x()), "seeded horizontal x");
        equal(4592058055151265056L, bits(orb.velocity().y()), "seeded vertical y");
        equal(4590222503965389776L, bits(orb.velocity().z()), "seeded horizontal z");
        equal(true, orb.valueDirty(), "value dirty");
        var nullOrb = new ExperienceOrb(8, 148, new Vec3(.5, 2, .5), 0);
        equal(false, nullOrb.valueDirty(), "zero value stays default");
        var lavaOrb = new ExperienceOrb(7, 148, new Vec3(.5, 1, .5), 3);
        var lava = new Floor() {
            @Override public boolean inLavaBlock(ExperienceOrb o) { return true; }
        };
        // Upstream checks velocity at the beginning of the tick, before friction can act.
        var early = new ArrayList<Vec3>();
        var probe = new Floor() {
            @Override public boolean inLavaBlock(ExperienceOrb o) { return lava.inLavaBlock(o); }
            @Override public void matchMerges(ExperienceOrb o) { early.add(o.velocity()); }
        };
        lavaOrb.tick(probe, 0, List.of(), List.of());
        Vec3 bounce = early.getFirst();
        equal(4579514700114427904L, bits(bounce.x()), "seeded lava horizontal x");
        equal(4596373779801702400L, bits(bounce.y()), "seeded lava vertical y");
        equal(4590167697014128640L, bits(bounce.z()), "seeded lava horizontal z");
        equal(true, lavaOrb.syncRequired(), "lava forced synchronization");
    }

    private static void noGravity() {
        // Four scalar checkpoints from the pinned Calx orb tick and its stone-floor reference model.
        var floor = new Floor();
        var orb = new ExperienceOrb(7, 148, new Vec3(.5, 8, .5), 3);
        orb.setVelocity(new Vec3(0, -0.0, 0));
        orb.setNoGravity(true);
        orb.tick(floor, 0, List.of(), List.of());
        equal(bits(8), bits(orb.position().y()), "weightless orb remains in place");
        equal(bits(-0.0), bits(orb.velocity().y()), "no artificial gravity impulse");
        equal(1, orb.age(), "weightless orb still ages");
        orb.setNoGravity(false);
        orb.tick(floor, 1, List.of(), List.of());
        equal(bits(8 - .03), bits(orb.position().y()), "gravity resumes next tick");
        equal(bits(-.03 * (double) .98F), bits(orb.velocity().y()), "gravity then drag");

        var gentle = new ExperienceOrb(8, 149, new Vec3(.5, 1, .5), 3);
        gentle.setNoGravity(true);
        gentle.setVelocity(new Vec3(0, -.01, 0));
        gentle.tick(floor, 0, List.of(), List.of());
        equal(bits(1), bits(gentle.position().y()), "gentle contact does not cross floor");
        equal(true, gentle.onGround(), "gentle contact with floor");
        equal(bits(.01 * .4), bits(gentle.velocity().y()), "bounce threshold uses current gravity");

        var water = new Floor() {
            @Override public boolean underwaterEyes(ExperienceOrb o) { return true; }
        };
        gentle.setVelocity(new Vec3(.25, 0, -.25));
        gentle.tick(water, 1, List.of(), List.of());
        equal(bits(1 + (double) .0005F), bits(gentle.position().y()), "underwater displacement");
        equal(bits((double) .0005F * (double) .98F), bits(gentle.velocity().y()), "water still lifts weightless orbs");
    }

    private static void movementOracle() throws IOException {
        try (var resource = ExperienceOrbTest.class.getResourceAsStream("/calcite/game/orb-oracle-26.4.1.bin")) {
            if (resource == null) throw new IOException("upstream orb fixture missing");
            var in = new DataInputStream(resource);
            equal(0x43474f32, in.readInt(), "orb fixture signature");
            var orb = new ExperienceOrb(7, 148, new Vec3(.5, 2, .5), 3);
            int falling = runFixture(in, orb, List.of());
            equal(40, orb.age(), "falling simulation tick count");
            var followingOrb = new ExperienceOrb(8, 149, new Vec3(.5, 1, .5), 3);
            var player = new ExperienceOrb.Player(1, 0, new Vec3(3.5, 1, .5), 1.62F, false, false);
            int following = runFixture(in, followingOrb, List.of(player));
            equal(1, followingOrb.following().id(), "follows nearest");
            equal(6, falling, "falling fixture count");
            equal(5, following, "following fixture count");
            equal(-1, in.read(), "fixture exhausted");
            System.out.println("Experience orb oracle: " + (falling + following) + " exact checkpoints, seven values each.");
        }
    }

    private static int runFixture(DataInputStream in, ExperienceOrb orb, List<ExperienceOrb.Player> players) throws IOException {
        int count = in.readInt();
        if (count < 8 || count > 1000 || count % 8 != 0) throw new IOException("invalid orb fixture");
        var world = new Floor();
        long current = 0;
        for (int i = 0; i < count / 8; i++) {
            long next = in.readLong();
            if (next <= current || next > 100) throw new IOException("invalid orb fixture tick " + next);
            while (current < next) {
                orb.tick(world, 0, players, List.of());
                ++current;
            }
            var p = orb.position();
            var v = orb.velocity();
            long[] got = {bits(p.x()), bits(p.y()), bits(p.z()), bits(v.x()), bits(v.y()), bits(v.z()), orb.onGround() ? 1 : 0};
            for (int j = 0; j < got.length; j++) equal(in.readLong(), got[j], "orb oracle tick " + next + ", coordinate " + j);
        }
        return count / 8;
    }

    // Calx test.experience_orb.kept_followed, including a reused numeric entity ID.
    private static void followedBody() {
        var floor=new Floor();var at=new Vec3(.5,1,.5);
        var old=new ExperienceOrb.Player(8,1,new Vec3(3.5,1,.5),1.62F,false,false);
        var reborn=new ExperienceOrb.Player(8,2,new Vec3(-2.5,1,.5),1.62F,false,false);
        var other=new ExperienceOrb.Player(12,5,new Vec3(2.5,1,.5),1.62F,false,false);
        var went=new ExperienceOrb.Player(8,1,new Vec3(-1.5,1,.5),1.62F,false,false);
        var orb=new ExperienceOrb(13,154,at,3);
        orb.tick(floor,0,List.of(old),List.of());
        orb.tick(floor,0,List.of(),List.of());
        equal(null,orb.following(),"left");
        orb.tick(floor,0,List.of(old),List.of());
        orb.tick(floor,0,List.of(reborn),List.of());
        equal(reborn,orb.following(),"respawn takes new body");
        orb.tick(floor,0,List.of(other),List.of());
        equal(other,orb.following(),"nearby replacement");
        orb.tick(floor,0,List.of(old),List.of());
        orb.tick(floor,0,List.of(other),List.of(went));
        equal(went,orb.following(),"retained in other level");
        orb.tick(floor,0,List.of(),List.of(reborn));
        equal(null,orb.following(),"never picks new target in another level");
    }

    private static void lifecycle() {
        var spot = new Vec3(.5, 1, .5);
        var first = new ExperienceOrb(7, 7, spot, 3);
        first.restoreFields(new ExperienceOrb.Saved((short) 5, (short) 100, (short) 3, 1));
        var second = new ExperienceOrb(47, 47, spot, 3);
        second.restoreFields(new ExperienceOrb.Saved((short) 5, (short) 50, (short) 3, 2));
        equal(true, first.takeIn(second), "merge same value at ID +40");
        equal(3, first.count(), "merged count");
        equal(50, first.age(), "younger age");
        equal(true, second.removed(), "merged orb removed");
        equal(false, first.takeIn(new ExperienceOrb(8, 8, spot, 3)), "IDs not matching");
        equal(false, first.takeIn(new ExperienceOrb(87, 87, spot, 1)), "values not matching");
        equal(true, first.mergeAward(47, 3), "award coalescing");
        equal(0, first.age(), "award resets age");
        equal(List.of(2477, 17, 3, 3), ExperienceOrb.split(2500), "large split");
        equal(List.of(7, 7, 1, 1), ExperienceOrb.split(16), "small split");
        equal(List.of(), ExperienceOrb.split(0), "zero split");
        equal(false, first.hurt(1, true, false, false), "invulnerable");
        equal(true, first.hurt(1.25F, false, false, false), "normal hit");
        equal(3, first.health(), "fractional hit truncates final health");
        equal(true, first.velocityDirty(), "orb movement after hit");
        first.restoreFields(new ExperienceOrb.Saved((short) 5, (short) 5999, (short) 3, -1));
        equal(1, first.count(), "unusable saved count defaults to one");
        first.tick(new Floor(), 0, List.of(), List.of());
        equal(true, first.removed(), "lifetime completed");
    }

    private static class Floor implements ExperienceOrb.World {
        @Override public List<BodyKinematics.Contact> blocks(Aabb a) {
            if (a.minY() > 1.000001) return List.of();
            List<BodyKinematics.Contact> out = new ArrayList<>();
            for (int z = (int) Math.floor(a.minZ() - 1.0E-7); z <= (int) Math.floor(a.maxZ() + 1.0E-7); z++) {
                for (int x = (int) Math.floor(a.minX() - 1.0E-7); x <= (int) Math.floor(a.maxX() + 1.0E-7); x++) {
                    out.add(new BodyKinematics.Contact(new BlockPos(x, 0, z),
                            ShapeCollision.Shape.of(new Aabb(x, 0, z, x + 1, 1, z + 1))));
                }
            }
            return out;
        }
    }

    private static long bits(double number) { return Double.doubleToRawLongBits(number); }
    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
