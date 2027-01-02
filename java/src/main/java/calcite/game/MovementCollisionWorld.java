package calcite.game;

import calcite.game.AuthoritativeMovement.Body;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.AuthoritativeMovement.Physics;
import calcite.game.AuthoritativeMovement.Snapshot;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;

/** Shape-based player collision adapter; backed by the caller's owner-thread level. */
public class MovementCollisionWorld implements AuthoritativeMovement.World {
    private static final double EPS = 1.0E-7;
    private static final double SHAPE_MARGIN = 1.0E-5F;

    public enum Query { PHYSICS, PLACEMENT }

    public interface Geometry {
        /** Shapes in the correct order, grouped by a block/contact, in absolute coordinates. */
        List<BodyKinematics.Contact> blocks(Snapshot state, Aabb area, Query context);
        default boolean anyBlockContact(Snapshot state,Aabb area,Query context,
                                        java.util.function.Predicate<BodyKinematics.Contact> predicate) {
            for(var contact:blocks(state,area,context))if(predicate.test(contact))return true;
            return false;
        }
        default List<Aabb> entities(Snapshot state, Aabb area) { return List.of(); }
        default BlockRaycast.Border border(Snapshot state) { return null; }
        boolean isAir(Snapshot state, BlockPos cell);
        default boolean factsReady(Snapshot state) { return true; }
        default boolean crouching(Snapshot state) { return false; }
        default double fallDistance(Snapshot state) { return 0; }
        default boolean slowFalling(Snapshot state) { return false; }
        default Vec3 jump(Snapshot state) {
            Vec3 v = state.physics().velocity();
            return new Vec3(v.x(), Math.max(v.y(), (double) .42F), v.z());
        }
        default float speedFactor(Snapshot state, Vec3 feet, BlockPos supportingBlock) { return 1; }
        default float bounceFactor(Snapshot state, Vec3 feet, BlockPos supportingBlock) { return 0; }
    }

    private final Geometry level;

    /** Native Living/Body.make_stuck's four ordinary stock multipliers.
     * An installed receipt is transient and one-shot, owned by this player's
     * collision owner, not a packet-supplied velocity or position. A future
     * actual block owner must also reset its fall distance and preserve
     * native server-travel ordering before issuing the receipt. */
    protected enum NativeStuck {
        WEB(.25,(double).05F,.25), WEAVING_WEB(.5,.25,.5),
        BERRY((double).8F,.75,(double).8F),
        POWDER_SNOW((double).9F,1.5,(double).9F);
        final double x,y,z;
        NativeStuck(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        Vec3 scale(Vec3 v){return new Vec3(v.x()*x,v.y()*y,v.z()*z);}
    }
    private NativeStuck nextStuck;
    /** Restricted to the owner subclass; the ordinary packet ingress does
     * not call this. No arbitrary multipliers or extra movement are admitted. */
    protected final void nativeStuck(NativeStuck source){nextStuck=Objects.requireNonNull(source);}
    protected final boolean nativeStuckPending(){return nextStuck!=null;}

    public MovementCollisionWorld(Geometry level) { this.level = Objects.requireNonNull(level); }

    @Override
    public Physics simulate(Snapshot state, Vec3 requested, boolean clientGround) {
        Physics prior = state.physics();
        if (!level.factsReady(state)) {
            return new Physics(AuthoritativeMovement.add(prior.position(), requested), prior.velocity(), prior.onGround(),
                    prior.horizontalCollision(), prior.verticalCollision(), prior.verticalBelow(), prior.supportingBlock(), prior.blockless());
        }
        Body body = state.profile().body();
        Aabb mine = state.box();
        double step = body.stepHeight();
        var expanded = new Aabb(mine.minX(), mine.minY() - step - EPS, mine.minZ(), mine.maxX(), mine.maxY() + step, mine.maxZ())
                .sweep(requested.x(), requested.y(), requested.z()).inflate(EPS, EPS, EPS);
        List<Aabb> near = state.profile().mode() == Mode.SPECTATOR ? List.of() : level.entities(state, expanded);
        // Native client_move collects nearby colliders for the original
        // requested leg. Living.move_self then consumes unstuck_move before
        // edge backoff and collision. No-physics and not-ready branches do
        // not consume; rejected packets which reached simulation do.
        boolean unstuck=!body.noPhysics()&&nextStuck!=null;
        Vec3 slowed=requested;
        if(unstuck){slowed=nextStuck.scale(requested);nextStuck=null;}
        Vec3 delta = body.noPhysics() ? requested : backOff(state, slowed, near);
        var contacts = contacts(state);
        var motion = BodyKinematics.resolve(contacts, near, mine, state.position(), delta, body.stepHeight(),
                prior.onGround(), true, body.noPhysics(), prior.blockless(), prior.verticalCollision(), prior.verticalBelow(),
                prior.supportingBlock());
        Vec3 location = motion.updatePosition() ? AuthoritativeMovement.add(prior.position(), motion.displacement()) : prior.position();
        Vec3 velocity = prior.onGround() && !clientGround && requested.y() > 0 ? level.jump(state) : prior.velocity();
        // Native jump precedes unstuck_move; any previously kept or drawn
        // motion, including the jump, is zero before bounce and speed factor.
        if(unstuck)velocity=new Vec3(0.0,0.0,0.0);
        if (!body.noPhysics()) {
            boolean hit = motion.hitX() || motion.hitZ() || (delta.y() != 0 && motion.verticalCollision());
            if (hit) {
                double x = motion.hitX() ? -velocity.x() * 0 : velocity.x();
                double y = velocity.y();
                double z = motion.hitZ() ? -velocity.z() * 0 : velocity.z();
                if (motion.verticalCollision()) {
                    double gravity = BodyKinematics.effectiveGravity(body.gravity(), false, level.slowFalling(state), y);
                    double bounce = motion.verticalBelow() && -y > gravity && !level.crouching(state)
                            ? Math.max(0, level.bounceFactor(state, location, motion.support())) : 0;
                    double compensation = 0, drag = 1;
                    if (bounce > 0) {
                        double portion = motion.displacement().y() / y;
                        compensation = portion * gravity;
                        drag = 1 + portion * ((double) .98F - 1);
                    }
                    y = (compensation - y) * drag * bounce;
                }
                velocity = new Vec3(x, y, z);
            }
            if (!state.profile().abilities().flying() && !body.gliding()) {
                double speed = level.speedFactor(state, location, motion.support());
                velocity = new Vec3(velocity.x() * speed, velocity.y(), velocity.z() * speed);
            }
        }
        return new Physics(location, velocity, motion.onGround(), motion.hitX() || motion.hitZ(), motion.verticalCollision(),
                motion.verticalBelow(), motion.support(), body.noPhysics() ? prior.blockless() : motion.onGround() && motion.support() == null);
    }

    /** The native player's own server travel is client-owned. Never jump,
     * back off or consume a stuck multiplier on this already verified
     * neutral dry path; preserve old support on an exactly zero-Y move. */
    final BodyKinematics.Move heldDryPlayerMove(Snapshot state,Vec3 wanted){
        if(nextStuck!=null||!level.factsReady(state))return null;
        var b=state.box();var p=state.physics();
        var area=b.sweep(wanted.x(),wanted.y(),wanted.z()).inflate(1,1,1);
        var others=level.entities(state,area);
        if(!others.isEmpty())return null;
        return BodyKinematics.resolve(contacts(state),others,b,state.position(),wanted,state.profile().body().stepHeight(),
                p.onGround(),false,false,p.blockless(),p.verticalCollision(),p.verticalBelow(),p.supportingBlock());
    }

    /** The actual native after-drag fluid exit clearance at the carried
     * body. Caller has certified its entire static held query shell. Not
     * a client move or boxFree admission/placement change. */
    final Boolean heldWaterExitClear(Snapshot state,Aabb target){
        if(nextStuck!=null||!level.factsReady(state))return null;
        if(level.anyBlockContact(state,target,Query.PHYSICS,ignored->true))return false;
        // Native uses the same real move's known hard colliders. This
        // source permits none; an unexpected one invalidates the cut.
        if(!entities(state,target).isEmpty())return null;
        var border=level.border(state);
        if(border!=null)for(var edge:border.shape(state.position().x(),state.position().z(),target))
            if(ShapeCollision.meets(edge,target))return false;
        return true;
    }

    @Override
    public boolean boxFree(Snapshot simulated, Aabb oldBox) {
        var border = level.border(simulated);
        Vec3 now = simulated.position();
        if (border != null && border.collides(now.x(), now.z(), oldBox)) return false;
        if (!level.factsReady(simulated)) return true;
        return !level.anyBlockContact(simulated,oldBox,Query.PHYSICS,ignored->true) && entities(simulated, oldBox).isEmpty();
    }

    @Override
    public boolean collidesWithAnythingNew(Snapshot state, Aabb old, Vec3 destination) {
        if (!level.factsReady(state)) return false;
        Vec3 p = state.position();
        Aabb target = state.box().move(destination.x() - p.x(), destination.y() - p.y(), destination.z() - p.z())
                .deflate(SHAPE_MARGIN);
        Aabb was = old.deflate(SHAPE_MARGIN);
        for (Aabb box : entities(state, target)) {
            if (!ShapeCollision.meets(box, was)) return true;
        }
        return level.anyBlockContact(state,target,Query.PLACEMENT,contact->{
            for(Aabb box:contact.shape().boxes())if(ShapeCollision.meets(box,was))return false;
            return true;
        });
    }

    @Override
    public boolean noBlocksAround(Snapshot snapped) {
        if (!level.factsReady(snapped)) return false;
        Aabb b = snapped.box().inflate(.0625, .0625, .0625);
        int x0 = floor(b.minX()), y0 = floor(b.minY() - .55), z0 = floor(b.minZ());
        int x1 = floor(b.maxX()), y1 = floor(b.maxY()), z1 = floor(b.maxZ());
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            if (!level.isAir(snapped, new BlockPos(x, y, z))) return false;
        }
        return true;
    }

    private BodyKinematics.Collisions contacts(Snapshot state) {
        return new BodyKinematics.Collisions() {
            @Override public List<BodyKinematics.Contact> blocks(Aabb area) { return level.blocks(state, area, Query.PHYSICS); }
            @Override public BlockRaycast.Border border() { return level.border(state); }
        };
    }

    private List<Aabb> entities(Snapshot s, Aabb a) {
        var area=a.inflate(EPS,EPS,EPS);
        var supplied=level.entities(s,area);
        // The geometry source selects relevant hard colliders; apply the same
        // feet-section admission as the move's swept query to larger boxes.
        List<Aabb> filtered=null;
        for(int i=0;i<supplied.size();i++){
            var box=supplied.get(i);
            if(!box.foundFrom(area)){
                if(filtered==null){
                    filtered=new ArrayList<>(supplied.size());
                    filtered.addAll(supplied.subList(0,i));
                }
            }else if(filtered!=null)filtered.add(box);
        }
        return filtered==null?supplied:filtered;
    }

    private Vec3 backOff(Snapshot state, Vec3 wanted, List<Aabb> near) {
        if (!level.crouching(state) || state.profile().abilities().flying() || wanted.y() > 0) return wanted;
        double step = state.profile().body().stepHeight(), fall = level.fallDistance(state);
        boolean above = state.physics().onGround() || (fall < step && !canFall(state, near, 0, 0, step - fall));
        if (!above) return wanted;
        double x = wanted.x(), z = wanted.z();
        double sx = stepSign(x), sz = stepSign(z);
        while (x != 0 && canFall(state, near, x, 0, step)) x = shorter(x, sx);
        while (z != 0 && canFall(state, near, 0, z, step)) z = shorter(z, sz);
        while (x != 0 && z != 0 && canFall(state, near, x, z, step)) {
            x = shorter(x, sx);
            z = shorter(z, sz);
        }
        return new Vec3(x, wanted.y(), z);
    }

    private boolean canFall(Snapshot state, List<Aabb> near, double dx, double dz, double height) {
        var b = state.box();
        Aabb under = new Aabb(b.minX() + EPS + dx, b.minY() - height - EPS, b.minZ() + EPS + dz,
                b.maxX() - EPS + dx, b.minY(), b.maxZ() - EPS + dz);
        if (level.anyBlockContact(state,under,Query.PHYSICS,ignored->true)) return false;
        var around = under.inflate(EPS, EPS, EPS);
        for (Aabb e : near) if (e.intersects(around)) return false;
        var border = level.border(state);
        return border == null || !border.collides(state.position().x(), state.position().z(), under);
    }

    private static double stepSign(double d) { return d > 0 ? .05 : d < 0 ? -.05 : 0; }
    private static double shorter(double d, double s) { return Math.abs(d) <= .05 ? 0 : d - s; }
    private static int floor(double v) { return (int) Math.floor(v); }
}
