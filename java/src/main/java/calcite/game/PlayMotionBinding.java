package calcite.game;

import calcite.game.AuthoritativeMovement.Angles;
import calcite.game.AuthoritativeMovement.Packet;
import calcite.game.AuthoritativeMovement.Result;
import calcite.game.AuthoritativeMovement.Rules;
import calcite.game.AuthoritativeMovement.Teleport;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerAbilitiesRequest;
import calcite.wire.ProtocolException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Owner-thread adapter from verified Play movement packet bodies to the gameplay controller.
 * Authentication, phase/owner routing, output framing and socket ownership remain outside it.
 */
public final class PlayMotionBinding {
    private static final Set<Integer> IDS = Set.of(id("accept_teleportation"), id("move_player_pos"),
            id("move_player_pos_rot"), id("move_player_rot"), id("move_player_status_only"), id("client_tick_end"), id("player_loaded"));

    private final AuthoritativeMovement controller;
    private final Supplier<Rules> rules;
    private final BooleanSupplier runs;
    private final boolean onFootInput, flightInput;
    private int inputFlags;
    private boolean shift;
    public record OnFootInput(int lastFlags,boolean shift) {}

    /** A null result means the packet had no motion outcome. */
    public record Reply(Result result, AuthoritativeMovement.Snapshot snapshot) {
        public String disconnectKey() { return result == null ? null : result.disconnectKey(); }
        public byte[] correctionPacket() {
            return result == null || result.correction() == null ? null : encodeTeleport(result.correction());
        }
    }

    public PlayMotionBinding(AuthoritativeMovement controller, Supplier<Rules> rules, BooleanSupplier runs) {
        this(controller,rules,runs,false);
    }

    /** Explicit dry, ordinary Survival input ownership; do not combine with a held ingress input owner. */
    public PlayMotionBinding(AuthoritativeMovement controller, Supplier<Rules> rules, BooleanSupplier runs,boolean onFootInput) {
        this(controller,rules,runs,onFootInput,false);
    }

    /** The owner may opt into the flight request; trusted abilities still determine whether it applies. */
    public PlayMotionBinding(AuthoritativeMovement controller,Supplier<Rules> rules,BooleanSupplier runs,
                             boolean onFootInput,boolean flightInput){
        this.controller = Objects.requireNonNull(controller);
        this.rules = Objects.requireNonNull(rules);
        this.runs = Objects.requireNonNull(runs);
        this.onFootInput=onFootInput;
        this.flightInput=flightInput;
    }

    public void observeStockSprintCommand(boolean active){controller.observeStockSprintCommand(active);}
    public boolean ownsOnFootInput(){return onFootInput;}
    public Optional<OnFootInput> onFootInput(){return onFootInput?Optional.of(new OnFootInput(inputFlags,shift)):Optional.empty();}
    public Reply receiveOnFootInput(byte[] body)throws ProtocolException{
        if(!onFootInput)throw new IllegalStateException("motion owner has no on-foot input route");
        var decoded=PlayHeldInputPackets.read(body);
        if(!(decoded instanceof PlayHeldInputPackets.Input input))throw new ProtocolException("not ordinary on-foot input");
        inputFlags=input.flags();
        var snapshot=controller.snapshot();
        if(snapshot.loaded()){shift=(inputFlags&PlayerHeldInput.SHIFT)!=0;controller.observeStockShift(shift);}
        return new Reply(null,snapshot); // Dimensions change on the player's tick, not through the wire flag.
    }

    public boolean ownsFlightInput(){return flightInput;}

    public Reply receiveFlightRequest(byte[] body)throws ProtocolException{
        if(!flightInput)throw new IllegalStateException("motion owner has no player abilities route");
        var request=PlayPlayerAbilitiesRequest.read(body);
        var before=controller.snapshot();
        var profile=before.profile();
        var authority=profile.abilities();
        boolean flying=request.wantsFlight()&&authority.mayFly();
        if(flying==authority.flying())return new Reply(null,before);
        controller.profile(new AuthoritativeMovement.Profile(profile.mode(),
                new AuthoritativeMovement.Abilities(flying,authority.mayFly(),authority.flyingSpeed()),
                profile.posture(),profile.body()));
        return new Reply(null,controller.snapshot());
    }

    public static boolean supports(int playPacketId) { return IDS.contains(playPacketId); }

    public Reply receive(byte[] playPacketBody) throws ProtocolException {
        return receive(PlayMovementPackets.read(playPacketBody));
    }

    public Reply receive(PlayMovementPackets.Inbound packet) {
        Result result = switch (packet) {
            case PlayMovementPackets.Position p -> move(new Vec3(p.x(), p.y(), p.z()), null, p.flags());
            case PlayMovementPackets.PositionRotation p -> move(new Vec3(p.x(), p.y(), p.z()), new Angles(p.yaw(), p.pitch()), p.flags());
            case PlayMovementPackets.Rotation p -> move(null, new Angles(p.yaw(), p.pitch()), p.flags());
            case PlayMovementPackets.StatusOnly p -> move(null, null, p.flags());
            case PlayMovementPackets.TeleportAccepted p -> controller.acceptTeleport(p.teleportId(), new Vec3(p.x(), p.y(), p.z()),
                    new Angles(p.yaw(), p.pitch()), rules.get(), runs.getAsBoolean());
            case PlayMovementPackets.PlayerLoaded ignored -> {
                controller.markLoaded();
                yield null;
            }
            case PlayMovementPackets.TickEnd ignored -> {
                controller.clientTickEnd();
                yield null;
            }
        };
        return new Reply(result, controller.snapshot());
    }

    public void beginOwnerTick() { controller.beginServerTick(); }

    public Reply endOwnerTick(boolean playerTickRan) {
        if(onFootInput&&playerTickRan)controller.updateOnFootPose(shift);
        var result = controller.endServerTick(playerTickRan);
        return new Reply(result, controller.snapshot());
    }

    /** Same-position absolute teleport for a rebuilt Play listener, without zeroing server velocity. */
    public byte[] resynchronizeRegistry() {
        var before = controller.snapshot();
        controller.beginServerTick();
        var teleport = controller.teleport(before.position(), before.facing());
        var after = controller.snapshot().physics();
        controller.updatePhysics(new AuthoritativeMovement.Physics(after.position(), before.physics().velocity(),
                after.onGround(), after.horizontalCollision(), after.verticalCollision(), after.verticalBelow(),
                after.supportingBlock(), after.blockless()));
        return encodeTeleport(teleport);
    }

    /** The trusted stock neutral-space owner already proved its held destination.
     * Native perform_teleport keeps all client Relative bits, then settles
     * the non-gliding server Y and on-ground state. */
    public Teleport localRelativeHeld(Vec3 wireDelta){
        var before=controller.snapshot();
        double toY=before.position().y()+wireDelta.y();
        if(!before.loaded()||before.awaitingTeleport()||before.profile().body().noPhysics()
                ||!before.profile().body().alive()||before.profile().body().gliding()||before.floating()||before.floatingTicks()!=0
                ||!Double.isFinite(toY)||toY<-20_000_000||toY>=20_000_000
                ||!Double.isFinite(wireDelta.x())||!Double.isFinite(wireDelta.z()))
            throw new IllegalStateException("local relative held owner unavailable");
        var correction=controller.teleportRelative(wireDelta,new Angles(0F,0F),511);
        var p=controller.snapshot().physics();var v=p.velocity();
        controller.updatePhysics(new AuthoritativeMovement.Physics(p.position(),new Vec3(v.x(),v.y()*0.0,v.z()),
                true,p.horizontalCollision(),p.verticalCollision(),p.verticalBelow(),p.supportingBlock(),p.blockless()));
        return correction;
    }

    public int nextTeleportId() { return controller.nextTeleportId(); }
    public Teleport changeRealm(AuthoritativeMovement.World destination,Vec3 to,Angles look) {
        return controller.changeRealm(destination,to,look);
    }

    public Teleport respawn(AuthoritativeMovement.World destination,Vec3 to,Angles look){
        var moved=controller.respawn(destination,to,look);
        inputFlags=0;shift=false;
        return moved;
    }
    public AuthoritativeMovement.Snapshot snapshot() { return controller.snapshot(); }
    public void gliding(boolean enabled) { controller.gliding(enabled); }
    public void velocity(calcite.game.Vec3 velocity) {
        var old=controller.snapshot().physics();
        controller.updatePhysics(new AuthoritativeMovement.Physics(old.position(),velocity,old.onGround(),
                old.horizontalCollision(),old.verticalCollision(),old.verticalBelow(),old.supportingBlock(),old.blockless()));
    }
    public void useItemRotation(float yaw,float pitch) { controller.useItemRotation(yaw,pitch); }

    public static byte[] encodeTeleport(Teleport teleport) {
        var p = teleport.position();
        var v = teleport.velocity();
        var a = teleport.angles();
        return PlayJoinBootstrap.writePosition(new PlayJoinBootstrap.PlayerPosition(teleport.id(), p.x(), p.y(), p.z(),
                v.x(), v.y(), v.z(), a.yaw(), a.pitch(), teleport.relatives()));
    }

    private Result move(Vec3 p, Angles a, int flags) {
        return controller.move(new Packet(p, a, flags), rules.get(), runs.getAsBoolean());
    }

    private static int id(String name) {
        return PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.SERVERBOUND, name);
    }
}
