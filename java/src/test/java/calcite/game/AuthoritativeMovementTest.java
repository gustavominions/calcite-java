package calcite.game;

import calcite.game.AuthoritativeMovement.Abilities;
import calcite.game.AuthoritativeMovement.Angles;
import calcite.game.AuthoritativeMovement.Body;
import calcite.game.AuthoritativeMovement.Cancel;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.AuthoritativeMovement.Outcome;
import calcite.game.AuthoritativeMovement.Packet;
import calcite.game.AuthoritativeMovement.Physics;
import calcite.game.AuthoritativeMovement.Posture;
import calcite.game.AuthoritativeMovement.Profile;
import calcite.game.AuthoritativeMovement.Rules;
import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.BodyKinematics.Contact;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class AuthoritativeMovementTest {
    private static final Vec3 ZERO = new Vec3(0, 0, 0);
    private static final Vec3 START = new Vec3(.5, -60, .5);
    private static final Angles STRAIGHT = new Angles(0, 0);

    public static void main(String[] args) {
        loadingAndCadence();
        teleportHandshake();
        relativeTeleport();
        flight();
        dedicatedServerSpeedChecks();
        stateModes();
        wallSnappingAndPlugins();
        floatingClock();
        crouchEdge();
        System.out.println("Authoritative movement: load/teleport/tick order, pinned fast-flight checks, collision/rejection, and float cases passed.");
    }

    private static void loadingAndCadence() {
        var player = new AuthoritativeMovement(new Fixture(), START, STRAIGHT);
        equal(Outcome.NOT_LOADED, player.move(turn(30, 30), Rules.DEFAULT, true).outcome(), "angle ignored before loading");
        equal(STRAIGHT, player.snapshot().facing(), "no rotation before loaded");
        for (int i = 0; i < 59; i++) tick(player);
        equal(false, player.snapshot().loaded(), "load timeout not reached before 60");
        tick(player);
        equal(true, player.snapshot().loaded(), "automatic 60-tick load");

        var first = player.move(move(.75, -60, 1, 3), Rules.DEFAULT, true);
        equal(Outcome.ACCEPTED, first.outcome(), "first position packet");
        equal(new Vec3(.25, 0, .5), first.state().knownMovement(), "accepted delta");
        equal(true, first.state().physics().onGround(), "ground from flags");
        equal(true, first.state().physics().horizontalCollision(), "horizontal flag");
        equal(true, first.acted(), "nontrivial movement keeps player active");
        player.clientTickEnd();
        equal(new Vec3(.25, 0, .5), player.snapshot().knownMovement(), "move kept for this client tick");
        player.clientTickEnd();
        equal(ZERO, player.snapshot().knownMovement(), "empty client tick clears known movement");

        equal(Outcome.ACCEPTED, player.move(move(1, -60, 1, 0), Rules.DEFAULT, true).outcome(), "first packet after barrier");
        equal(Outcome.DISCONNECTED, player.move(move(1.1, -60, 1, 0), Rules.DEFAULT, true).outcome(), "duplicate position in client tick rejected");
        var invalid = loaded(new Fixture(), START);
        equal(AuthoritativeMovement.INVALID_MOVEMENT,
                invalid.move(move(Double.NaN, -60, 1, 0), Rules.DEFAULT, true).disconnectKey(), "non-number position rejected");
        equal(AuthoritativeMovement.INVALID_MOVEMENT,
                loaded(new Fixture(), START).move(turn(0, Float.POSITIVE_INFINITY), Rules.DEFAULT, true).disconnectKey(), "nonfinite angle rejected");
    }

    private static void teleportHandshake() {
        var p = loaded(new Fixture(), START);
        var initial = p.teleport(new Vec3(2, 3, 4), STRAIGHT);
        equal(1, initial.id(), "first correction ID");
        equal(true, p.snapshot().awaitingTeleport(), "requires acknowledgement");
        equal(Outcome.STALE_TELEPORT, p.acceptTeleport(initial.id() - 1, START, STRAIGHT, Rules.DEFAULT, true).outcome(), "old acknowledgement ignored");
        var onlyTurn = p.move(new Packet(new Vec3(3, 5, 6), new Angles(235, -100), 0), Rules.DEFAULT, true);
        equal(Outcome.AWAITING_TELEPORT, onlyTurn.outcome(), "no translation before matching ack");
        equal(new Vec3(2, 3, 4), onlyTurn.state().position(), "sent position held");
        equal(new Angles(-125, -90), onlyTurn.state().facing(), "rotation still wraps and clamps");
        p.clientTickEnd();
        for (int i = 0; i < 20; i++) tick(p);
        equal(null, p.move(turn(5, 0), Rules.DEFAULT, true).correction(), "not resent on the 20th tick");
        tick(p);
        var resend = p.move(turn(10, 0), Rules.DEFAULT, true);
        equal(Outcome.AWAITING_TELEPORT, resend.outcome(), "resend still awaits");
        equal(initial.id() + 1, resend.correction().id(), "new teleport sequence");
        equal(new Angles(5, 0), resend.correction().angles(), "resends previously stored turn first");
        equal(new Angles(10, 0), resend.state().facing(), "accepted turn after send");
        p.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL,
                new Posture(false, false, false, false, true), Body.PLAYER));
        var ack = p.acceptTeleport(resend.correction().id(), resend.correction().position(), STRAIGHT, Rules.DEFAULT, true);
        equal(Outcome.ACCEPTED, ack.outcome(), "active teleport acknowledged");
        equal(false, ack.state().awaitingTeleport(), "awaiting cleared");
        equal(false, ack.state().profile().posture().changingDimension(), "completed change cleared");
        equal(false, ack.state().physics().onGround(), "ack is not a grounded position packet");
        equal(AuthoritativeMovement.INVALID_MOVEMENT,
                p.acceptTeleport(resend.correction().id(), resend.correction().position(), STRAIGHT, Rules.DEFAULT, true).disconnectKey(),
                "duplicate active acknowledgement rejected");
    }

    private static void relativeTeleport() {
        var p = loaded(new Fixture(), START);
        p.move(move(1.5, -60, 1.5, 0), Rules.DEFAULT, true);
        var v = p.snapshot().physics().velocity();
        equal(ZERO, v, "client-known movement differs from server velocity");
        equal(new Vec3(1, 0, 1), p.snapshot().knownMovement(), "known movement accumulated");
        int flags = AuthoritativeMovement.REL_X | AuthoritativeMovement.REL_Y | AuthoritativeMovement.REL_Z
                | AuthoritativeMovement.REL_YAW | AuthoritativeMovement.REL_PITCH | AuthoritativeMovement.ROTATE_DELTA
                | AuthoritativeMovement.DELTA_X | AuthoritativeMovement.DELTA_Y | AuthoritativeMovement.DELTA_Z;
        var delta = new Vec3(.5, 3, -1.5);
        var turn = new Angles(90, 90);
        var correction = p.teleportRelative(delta, turn, flags);
        equal(delta, correction.position(), "relative coordinates left on the wire");
        equal(turn, correction.angles(), "relative angles left on the wire");
        equal(flags, correction.relatives(), "native relative bits");
        equal(ZERO, correction.velocity(), "server sends zero deltas for keep flags");
        equal(new Vec3(2, -57, 0), p.snapshot().position(), "absolute server coordinates");
        equal(new Vec3(0, -1, 1), p.snapshot().physics().velocity(), "known movement rotated pitch first then yaw");
        equal(new Angles(90, 90), p.snapshot().facing(), "relative server rotation");
    }

    // src/test/play.calx::fast_flight: 30 blocks taken at ten-times flight, then rejected at default speed.
    private static void flight() {
        var player = loaded(new Fixture(), START);
        player.profile(new Profile(Mode.CREATIVE, new Abilities(true, true, .5F), Posture.ON_FOOT, Body.PLAYER));
        var plus30 = player.move(move(.5, -30, .5, 0), Rules.DEFAULT, true);
        equal(Outcome.ACCEPTED, plus30.outcome(), "fast flight");
        equal(null, plus30.correction(), "fast configured flight stays accepted");
        player.clientTickEnd();
        tick(player);
        player.profile(new Profile(Mode.CREATIVE, new Abilities(true, true, .05F), Posture.ON_FOOT, Body.PLAYER));
        var ordinary = player.move(move(.5, 0, .5, 0), Rules.DEFAULT, true);
        equal(Outcome.TOO_QUICK, ordinary.outcome(), "same move at default flight speed");
        equal(new Vec3(.5, -30, .5), ordinary.correction().position(), "server correction to accepted position");
        equal(ZERO, ordinary.correction().velocity(), "absolute correction zeroes speculative velocity");

        Body gliding = new Body(PlayerPose.FALL_FLYING, 1, .6F, false, true, false, false, 0, .08, true);
        var glide = loaded(new Fixture(), START);
        glide.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, Posture.ON_FOOT, gliding));
        equal(Outcome.ACCEPTED, glide.move(move(.5, -45, .5, 0), Rules.DEFAULT, true).outcome(), "normal elytra allowance");
        glide.clientTickEnd();
        tick(glide);
        equal(Outcome.ACCEPTED, glide.move(move(.5, 0, .5, 0), new Rules(true, false, false), true).outcome(),
                "configured elytra bypass");
        var paused = loaded(new Fixture(), START);
        equal(Outcome.ACCEPTED, paused.move(move(.5, -18, .5, 0), Rules.DEFAULT, false).outcome(), "frozen simulation accepts without packet counting");
        equal(0, paused.snapshot().movePackets(), "frozen move does not count");
    }

    private static void stateModes() {
        var player = loaded(new Fixture(), START);
        player.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, new Posture(false, false, true, false, false), Body.PLAYER));
        var riding = player.move(new Packet(new Vec3(4, -60, 4), new Angles(45, 20), 0), Rules.DEFAULT, true);
        equal(Outcome.TURN_ONLY, riding.outcome(), "riding only turns player");
        equal(START, riding.state().position(), "riding leaves player position unchanged");
        equal(new Angles(45, 20), riding.state().facing(), "rider rotation applied");
        player.clientTickEnd();
        player.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, new Posture(false, false, false, true, false), Body.PLAYER));
        var resting = player.move(move(1, -60, .5, 0), Rules.DEFAULT, true);
        equal(Outcome.SLEEPING, resting.outcome(), "sleeping ignores movement");
        equal(null, resting.correction(), "small sleeping movement does not send correction");
        player.clientTickEnd();
        var bigger = player.move(new Packet(new Vec3(3, -60, .5), new Angles(400, 160), 0), Rules.DEFAULT, true);
        equal(Outcome.SLEEPING, bigger.outcome(), "still asleep");
        equal(new Angles(40, 160), bigger.correction().angles(), "sleep correction wire yaw/pitch wrapped");
        equal(new Angles(40, 90), bigger.state().facing(), "sleep correction server pitch clamped");

        var credits = loaded(new Fixture(), START);
        credits.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, new Posture(true, false, false, false, false), Body.PLAYER));
        equal(Outcome.CREDITS, credits.move(turn(75, 30), Rules.DEFAULT, true).outcome(), "end credits gate");
        equal(STRAIGHT, credits.snapshot().facing(), "credits preserve rotation");
    }

    // CAL-2459: dedicated-server movement policy and correction, without an item-use owner.
    private static void dedicatedServerSpeedChecks() {
        var fixture = new Fixture();
        fixture.floor = false;
        var player = loaded(fixture, new Vec3(.5, -35, .5));
        var noElytraCheck = new Rules(true, false, false);

        speedMove(player, -35, Rules.DEFAULT, false, "initial player report");
        speedMove(player, -25, Rules.DEFAULT, false, "ten-block survival move");
        speedMove(player, -10, Rules.DEFAULT, true, "fifteen-block survival move");

        player.profile(new Profile(Mode.CREATIVE, new Abilities(false, true, .05F), Posture.ON_FOOT, Body.PLAYER));
        speedMove(player, -10, Rules.DEFAULT, true, "creative does not bypass check");
        Body camera = new Body(PlayerPose.STANDING, 1, .6F, true, false, false, false, 0, .08, true);
        player.profile(new Profile(Mode.SPECTATOR, new Abilities(true, true, .05F), Posture.ON_FOOT, camera));
        speedMove(player, -10, Rules.DEFAULT, true, "spectator does not bypass check");

        player.profile(Profile.SURVIVAL);
        speedMove(player, -10, noElytraCheck, true, "elytra rule alone does not affect walking");
        speedMove(player, -10, new Rules(false, false, false), false, "player movement rule disables check");
        Body gliding = new Body(PlayerPose.FALL_FLYING, 1, .6F, false, true, false, false, 0, .08, true);
        player.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, Posture.ON_FOOT, gliding));
        speedMove(player, 5, Rules.DEFAULT, false, "fifteen-block elytra move");
        speedMove(player, 35, Rules.DEFAULT, true, "thirty-block elytra move");
        speedMove(player, 35, noElytraCheck, false, "elytra rule bypasses checking only while gliding");

        Body spinning = new Body(PlayerPose.SPIN_ATTACK, 1, .6F, false, false, true, false, 0, .08, true);
        var riptide = loaded(fixture, START);
        riptide.profile(new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, Posture.ON_FOOT, spinning));
        riptide.updatePhysics(new Physics(START, new Vec3(0, 2, 0), false, false, false, false, null, false));
        speedMove(riptide, -40, noElytraCheck, true, "riptide still uses the ordinary limit with velocity subtracted");
    }

    private static void speedMove(AuthoritativeMovement player, double y, Rules rules, boolean corrected, String name) {
        var from = player.snapshot().position();
        var to = new Vec3(.5, y, .5);
        var result = player.move(new Packet(to, null, 0), rules, true);
        equal(corrected ? Outcome.TOO_QUICK : Outcome.ACCEPTED, result.outcome(), name);
        equal(corrected ? from : to, result.state().position(), name + " position");
        equal(corrected, result.state().awaitingTeleport(), name + " correction pending");
        player.clientTickEnd();
        tick(player);
        if (corrected) {
            var correction = result.correction();
            equal(from, correction.position(), name + " correction target");
            equal(Outcome.ACCEPTED, player.acceptTeleport(correction.id(), from, correction.angles(), rules, true).outcome(),
                    name + " accepts its correction echo");
            tick(player);
        } else {
            equal(null, result.correction(), name + " no correction");
        }
    }

    private static void wallSnappingAndPlugins() {
        var fixture = new Fixture();
        fixture.wall = true;
        var player = loaded(fixture, START);
        var rejected = player.move(new Packet(new Vec3(2.5, -60, .5), new Angles(250, 10), 0), Rules.DEFAULT, true);
        equal(Outcome.BLOCKED, rejected.outcome(), "cannot enter a new wall");
        equal(true, rejected.movedWrongly(), "authoritative collision differed");
        equal(START, rejected.state().position(), "restored player position");
        equal(new Angles(-110, 10), rejected.state().facing(), "collision correction preserves requested turn");
        equal(List.of("reject"), fixture.movementEvents, "rejection side effects scheduled once");

        var creative = loaded(fixture, START);
        creative.profile(new Profile(Mode.CREATIVE, Abilities.SURVIVAL, Posture.ON_FOOT, Body.PLAYER));
        var creativeReject = creative.move(move(2.5, -60, .5, 0), Rules.DEFAULT, true);
        equal(Outcome.BLOCKED, creativeReject.outcome(), "creative still cannot enter a new wall");
        equal(false, creativeReject.movedWrongly(), "creative excluded from moved-wrongly check");

        var camera = loaded(fixture, START);
        camera.profile(new Profile(Mode.SPECTATOR, Abilities.SURVIVAL, Posture.ON_FOOT,
                new Body(PlayerPose.STANDING, 1, .6F, true, false, false, false, 0, .08, true)));
        equal(Outcome.ACCEPTED, camera.move(move(2.5, -60, .5, 0), Rules.DEFAULT, true).outcome(), "spectator body ignores solid walls");

        for (Cancel cancel : List.of(Cancel.MOVE, Cancel.MOVE_BLOCK)) {
            var listening = new Fixture();
            listening.policy = cancel;
            var controlled = loaded(listening, START);
            var result = controlled.move(new Packet(new Vec3(1.25, -60, .5), new Angles(20, 15), 0), Rules.DEFAULT, true);
            equal(cancel == Cancel.MOVE ? Outcome.CANCELLED_MOVE : Outcome.CANCELLED_BLOCK, result.outcome(), "plugin cancellation kind");
            equal(true, listening.proposal.crossesBlock(), "block transition proposed to listeners");
            equal(cancel == Cancel.MOVE ? STRAIGHT : new Angles(20, 15), result.state().facing(), "callback cancellation turn order");
            equal(List.of("reject", "finish"), listening.movementEvents, "plugin writes see the final corrected body");
        }
    }

    private static void floatingClock() {
        var midair = new Fixture();
        midair.floor = false;
        var player = loaded(midair, new Vec3(.5, 100, .5));
        var status = player.move(new Packet(null, null, 0), Rules.DEFAULT, true);
        equal(true, status.state().floating(), "empty bounds and no flight allowances");
        for (int i = 0; i < 80; i++) equal(false, tick(player).disconnects(), "80 vanilla ticks allowed");
        equal(AuthoritativeMovement.FLOATING, tick(player).disconnectKey(), "81st floating tick rejected");
        equal(160, AuthoritativeMovement.maximumFloatingTicks(.04), "gravity proportional limit");
        equal(80, AuthoritativeMovement.maximumFloatingTicks(.1), "gravity above normal retains limit");
        equal(Integer.MAX_VALUE, AuthoritativeMovement.maximumFloatingTicks(0), "no gravity disables threshold");

        var canFly = loaded(midair, new Vec3(.5, 100, .5));
        canFly.profile(new Profile(Mode.CREATIVE, new Abilities(false, true, .05F), Posture.ON_FOOT, Body.PLAYER));
        equal(false, canFly.move(new Packet(null, null, 0), Rules.DEFAULT, true).state().floating(), "flight permission prevents floating check");
        var nearFloor = loaded(new Fixture(), START);
        equal(false, nearFloor.move(new Packet(null, null, 0), Rules.DEFAULT, true).state().floating(), "solid floor prevents floating");
    }

    private static void crouchEdge() {
        var ledge = new Fixture();
        ledge.singleFloorCell = true;
        ledge.crouching = true;
        var start = new Vec3(.75, -60, .5);
        var grounded = new AuthoritativeMovement(ledge, new Physics(start, ZERO, true, false, true, true, null, false),
                STRAIGHT, Profile.SURVIVAL);
        var resolved = ledge.simulate(grounded.snapshot(), new Vec3(1.25, 0, 0), true);
        equal(true, resolved.position().x() < 1.31, "crouching horizontal move backed off edge");
        ledge.crouching = false;
        var ordinary = ledge.simulate(grounded.snapshot(), new Vec3(1.25, 0, 0), true);
        equal(2D, ordinary.position().x(), "non-crouching move does not back off");
    }

    private static AuthoritativeMovement.Result tick(AuthoritativeMovement m) {
        m.beginServerTick();
        return m.endServerTick(true);
    }
    private static AuthoritativeMovement loaded(Fixture world, Vec3 p) {
        var m = new AuthoritativeMovement(world, p, STRAIGHT);
        m.markLoaded();
        tick(m);
        m.beginServerTick();
        return m;
    }
    private static Packet move(double x, double y, double z, int flags) { return new Packet(new Vec3(x, y, z), null, flags); }
    private static Packet turn(float yaw, float pitch) { return new Packet(null, new Angles(yaw, pitch), 0); }

    private static final class Fixture extends MovementCollisionWorld {
        private final Terrain terrain;
        private boolean floor = true, wall, singleFloorCell, crouching;
        private Cancel policy = Cancel.NONE;
        private AuthoritativeMovement.Proposed proposal;
        private final List<String> movementEvents = new ArrayList<>();

        private Fixture() {
            this(new Terrain());
        }
        private Fixture(Terrain terrain) {
            super(terrain);
            this.terrain = terrain;
            this.terrain.fixture = this;
        }
        @Override public boolean listensForMove() { return policy != Cancel.NONE; }
        @Override public boolean listensForMoveBlock() { return policy != Cancel.NONE; }
        @Override public Cancel cancel(AuthoritativeMovement.Proposed p) { proposal = p; return policy; }
        @Override public void playerMoved(Snapshot player, Vec3 previous, boolean ground, boolean accepted, boolean up) {
            movementEvents.add(accepted ? "accept" : "reject");
        }
        @Override public void finishedWalk(Snapshot player) { movementEvents.add("finish"); }

        private static final class Terrain implements Geometry {
            private Fixture fixture;
            @Override public List<Contact> blocks(Snapshot state, Aabb a, Query query) {
                List<Contact> out = new ArrayList<>();
                if (fixture.floor && a.minY() < -60 && a.maxY() > -61) {
                    if (fixture.singleFloorCell) {
                        add(out, a, new BlockPos(0, -61, 0), new Aabb(0, -61, 0, 1, -60, 1));
                    } else {
                        int minX = (int) Math.floor(a.minX()), maxX = (int) Math.floor(a.maxX());
                        int minZ = (int) Math.floor(a.minZ()), maxZ = (int) Math.floor(a.maxZ());
                        for (int z = minZ; z <= maxZ; z++) for (int x = minX; x <= maxX; x++) {
                            add(out, a, new BlockPos(x, -61, z), new Aabb(x, -61, z, x + 1, -60, z + 1));
                        }
                    }
                }
                if (fixture.wall) add(out, a, new BlockPos(2, -60, 0), new Aabb(2, -60, 0, 3, -58, 1));
                return List.copyOf(out);
            }
            private static void add(List<Contact> out, Aabb a, BlockPos p, Aabb part) {
                if (a.intersects(part)) out.add(new Contact(p, ShapeCollision.Shape.of(part)));
            }
            @Override public boolean isAir(Snapshot state, BlockPos p) {
                if (p.y() <= -61 && fixture.floor && (!fixture.singleFloorCell || p.x() == 0 && p.z() == 0)) return false;
                return !fixture.wall || p.x() != 2 || p.z() != 0 || p.y() < -60 || p.y() > -59;
            }
            @Override public boolean crouching(Snapshot state) { return fixture.crouching; }
        }
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
