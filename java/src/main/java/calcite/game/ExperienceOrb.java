package calcite.game;

import calcite.wire.NbtCodec.*;
import calcite.world.WorldgenRandom.Legacy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

/** Movement and lifecycle of a Calcite experience orb; not yet the live entity store or packet tracker. */
public final class ExperienceOrb {
    public static final int LIFETIME = 6000;
    public static final float HEIGHT = .5F, EYES = HEIGHT * .85F;
    public static final double GRAVITY = .03;
    private static final int[] DENOMINATIONS = {2477, 1237, 617, 307, 149, 73, 37, 17, 7, 3};

    public record Player(int id, long object, Vec3 feet, float eyes, boolean spectator, boolean dead) {
        public Player { Objects.requireNonNull(feet); }
    }
    public record Saved(short health, short age, short value, int count) {}

    public interface World extends BodyKinematics.Collisions {
        default boolean underwaterEyes(ExperienceOrb orb) { return false; }
        default boolean inLavaBlock(ExperienceOrb orb) { return false; }
        default boolean blocked(ExperienceOrb orb, Aabb box) {
            for (var contact : blocks(box)) {
                for (Aabb part : contact.shape().boxes()) if (ShapeCollision.meets(part, box)) return true;
            }
            return false;
        }
        default List<Aabb> collisionEntities(ExperienceOrb orb) { return List.of(); }
        /** Actual saved-body receipt owner may supply native closest_space
         * after following and the start collision; default leaves all
         * existing detached/fresh/legacy orb movement unchanged. */
        default Vec3 savedBodyEscape(ExperienceOrb orb,boolean colliding,boolean followed,Legacy random){return null;}
        default float supportFriction(ExperienceOrb orb, BlockPos support) { return .6F; }
        default float speedFactor(ExperienceOrb orb, BlockPos support) { return 1; }
        default float blockBounce(ExperienceOrb orb, BlockPos support) { return 0; }
        default void applyBlockEffects(ExperienceOrb orb, Vec3 oldPosition) {}
        /** The actual requested move also establishes the order of its accepted axis legs. */
        default void applyBlockEffects(ExperienceOrb orb, Vec3 oldPosition,Vec3 requestedMove){
            applyBlockEffects(orb,oldPosition);
        }
        /** True when a completed fall produced the stock honey-slide entity event. */
        default boolean landed(ExperienceOrb orb,boolean silent){return false;}
        default void matchMerges(ExperienceOrb orb) {}
        default int minimumY() { return -64; }
    }

    private final int id;
    private final UUID uuid;
    private final float spin;
    private final Legacy bodyRandom;
    private Vec3 position, velocity;
    private int value, age, count = 1, health = 5, ticks;
    private boolean removed, onGround, verticalCollision, groundCollision, blocklessSupport;
    private boolean syncRequired, velocityDirty, valueDirty, noGravity;
    private Player following;
    private BlockPos support;

    /** Verified owner path for the bounded air-only saved orb; no new spawn random is consumed. */
    public static ExperienceOrb restoreAirborne(int id,UUID uuid,float spin,Vec3 position,Vec3 motion,
                                                Saved ticks,boolean noGravity) {
        return new ExperienceOrb(id,uuid,spin,position,motion,ticks,noGravity,null);
    }

    /** Native loaded calls made: consume the constructor UUID, then overlay saved identity/motion. */
    public static ExperienceOrb restoreSeeded(int id,long seed,UUID uuid,float spin,Vec3 position,Vec3 motion,
                                               Saved ticks,boolean noGravity){
        var rng=new Legacy(seed);drawUuid(rng);
        return new ExperienceOrb(id,uuid,spin,position,motion,ticks,noGravity,rng);
    }
    private ExperienceOrb(int id,UUID uuid,float spin,Vec3 position,Vec3 motion,Saved ticks,
                          boolean noGravity,Legacy bodyRandom) {
        this.bodyRandom=bodyRandom;
        this.id=id;this.uuid=Objects.requireNonNull(uuid);this.spin=spin;
        this.position=Objects.requireNonNull(position);this.velocity=Objects.requireNonNull(motion);
        this.noGravity=noGravity;this.syncRequired=true;
        restoreFields(ticks);
    }

    public ExperienceOrb(int id, long seed, Vec3 position, int value) {
        this(id, seed, position, value, new Vec3(0, 0, 0));
    }

    public ExperienceOrb(int id, long seed, Vec3 start, int value, Vec3 rough) {
        this(id,new Random(seed),start,value,rough);
    }
    /** Native owner retaining the entity's stream after the constructor. */
    public static ExperienceOrb seeded(int id,long seed,Vec3 start,int value){
        return new ExperienceOrb(id,new Legacy(seed),start,value,new Vec3(0,0,0));
    }
    private static UUID drawUuid(java.util.random.RandomGenerator rng){
        return new UUID(rng.nextLong() & -61441L | 16384L, rng.nextLong() & 4611686018427387903L | Long.MIN_VALUE);
    }
    private ExperienceOrb(int id,java.util.random.RandomGenerator rng,Vec3 start,int value,Vec3 rough){
        this.bodyRandom=rng instanceof Legacy legacy?legacy:null;
        this.id = id;
        this.position = Objects.requireNonNull(start);
        this.value = value;
        this.valueDirty = value != 0;
        uuid = drawUuid(rng);
        spin = rng.nextFloat() * 360F;
        double x = (rng.nextDouble() * .2 - .1) * 2, y = rng.nextDouble() * .2 * 2, z = (rng.nextDouble() * .2 - .1) * 2;
        double rx = rough.x(), ry = rough.y(), rz = rough.z();
        double lenSq = rx * rx + ry * ry + rz * rz;
        if (lenSq > 0 && rx * x + ry * y + rz * z < 0) { x *= -1; y *= -1; z *= -1; }
        double dist = Math.sqrt(lenSq);
        if (dist >= (double) 1.0E-5F) {
            Aabb box = box();
            double size = ((box.maxX() - box.minX()) + (box.maxY() - box.minY()) + (box.maxZ() - box.minZ())) / 3;
            double s = size * .5;
            position = new Vec3(start.x() + rx / dist * s, start.y() + ry / dist * s, start.z() + rz / dist * s);
        }
        velocity = new Vec3(x, y, z);
    }

    public java.util.Optional<Legacy.State> bodyRandomState(){return bodyRandom==null?java.util.Optional.empty():java.util.Optional.of(bodyRandom.snapshot());}
    public int id() { return id; }
    public UUID uuid() { return uuid; }
    public float spin() { return spin; }
    public Vec3 position() { return position; }
    public Vec3 velocity() { return velocity; }
    public int count() { return count; }
    public int value() { return value; }
    public int age() { return age; }
    public int health() { return health; }
    public boolean removed() { return removed; }
    public boolean onGround() { return onGround; }
    public boolean syncRequired() { return syncRequired; }
    public boolean velocityDirty() { return velocityDirty; }
    public boolean valueDirty() { return valueDirty; }
    public Player following() { return following; }
    public BlockPos support() { return support; }

    public boolean noGravity() { return noGravity; }
    public void setNoGravity(boolean value) { noGravity = value; }
    private double gravity() { return noGravity ? 0 : GRAVITY; }

    public void setVelocity(Vec3 v) { velocity = Objects.requireNonNull(v); }
    /** The stock resident owner has resolved an external body shove against
     * the held collision shell. Unlike tick(), this does not age, merge,
     * follow, apply friction, or consume a member of the orb stack. */
    public void applyResolvedPush(Vec3 at,Vec3 motion,boolean grounded,boolean vertically,BlockPos standing){
        position=Objects.requireNonNull(at);velocity=Objects.requireNonNull(motion);
        onGround=grounded;verticalCollision=vertically;groundCollision=grounded;
        support=standing;blocklessSupport=grounded&&standing==null;
        syncRequired=true;
    }
    /** Restore the saved ground flag before the first live tick. */
    public void restoreGround(boolean ground) { onGround=ground; }
    /** A player collected one member of this merged orb. */
    public void consumeOne() {
        if(removed||count<=0)throw new IllegalStateException("orb already removed");
        if(--count==0)removed=true;
    }

    public Aabb box() {
        return new Aabb(position.x() - .25, position.y(), position.z() - .25,
                position.x() + .25, position.y() + HEIGHT, position.z() + .25);
    }

    public void tick(World world, long time, List<Player> players, List<Player> away) {
        tick(world,time,players,kept->{
            Player now=null;
            for(Player p:players)if(sameObject(p,kept))now=p;
            for(Player p:away)if(sameObject(p,kept))now=p;
            return now;
        });
    }

    /** A retained body may live in another level; new targets must be local. */
    public void tick(World world,long time,List<Player> players,java.util.function.UnaryOperator<Player> retained) {
        if (removed) return;
        ++ticks;
        if (position.y() < world.minimumY() - 64.0) {
            removed = true;
            return;
        }
        List<Aabb> near = world.collisionEntities(this);
        boolean colliding = world.blocked(this, box());
        if (!colliding) {
            Aabb check = box().inflate(1.0E-7, 1.0E-7, 1.0E-7);
            for (Aabb other : near) if (other.intersects(check)&&other.foundFrom(check)) { colliding = true; break; }
        }
        if (world.underwaterEyes(this)) {
            double up = velocity.y() + (double) 5.0E-4F, maximum = .06F;
            velocity = new Vec3(velocity.x() * (double) .99F, up < maximum ? up : maximum, velocity.z() * (double) .99F);
        } else if (!colliding && !noGravity) velocity = new Vec3(velocity.x(), velocity.y() + -GRAVITY, velocity.z());

        if (world.inLavaBlock(this)) {
            var rng = new Random(uuid.getLeastSignificantBits() ^ time);
            float x = (rng.nextFloat() - rng.nextFloat()) * .2F;
            float z = (rng.nextFloat() - rng.nextFloat()) * .2F;
            velocity = new Vec3(x, .2F, z);
            syncRequired = true;
        }
        if (ticks % 20 == 1) world.matchMerges(this);
        if (removed) return;
        follow(players, retained);
        if(bodyRandom!=null){
            var escape=world.savedBodyEscape(this,colliding,following!=null,bodyRandom);
            if(escape!=null){velocity=escape;syncRequired=true;}
        }
        double fallSpeed = velocity.y();
        Vec3 before = position;
        Vec3 requested=velocity;
        var moved = BodyKinematics.resolve(world, near, box(), before, requested, 0, onGround, true, false,
                blocklessSupport, verticalCollision, groundCollision, support);
        if (moved.updatePosition()) {
            Vec3 d = moved.displacement();
            position = new Vec3(before.x() + d.x(), before.y() + d.y(), before.z() + d.z());
        }
        support = moved.support();
        onGround = moved.onGround();
        verticalCollision = moved.verticalCollision();
        groundCollision = moved.verticalBelow();
        blocklessSupport = onGround && support == null;
        double x = moved.hitX() ? -velocity.x() * 0 : velocity.x();
        double y = velocity.y();
        double z = moved.hitZ() ? -velocity.z() * 0 : velocity.z();
        if (verticalCollision) {
            double gravity = gravity();
            double restitution = groundCollision && -y > gravity ? world.blockBounce(this, support) * .8F : 0;
            double portion = restitution > 0 ? moved.displacement().y() / y : 0;
            double compensation = portion * gravity;
            double drag = 1 + portion * ((double) .98F - 1);
            y = (compensation - y) * drag * restitution;
        }
        double speed = world.speedFactor(this, support);
        velocity = new Vec3(x * speed, y, z * speed);
        world.applyBlockEffects(this,before,requested);
        float friction = .98F;
        if (onGround) friction *= world.supportFriction(this, support);
        double bounce = groundCollision && fallSpeed < -gravity() ? -fallSpeed * .4 : velocity.y() * (double) friction;
        velocity = new Vec3(velocity.x() * (double) friction, bounce, velocity.z() * (double) friction);
        if (++age >= LIFETIME) removed = true;
    }

    private void follow(List<Player> players,java.util.function.UnaryOperator<Player> retained) {
        if (following != null) following=retained.apply(following);
        if (following == null || following.spectator() || distance(following) > 64) {
            Player nearest = null;
            double best = 64;
            for (Player p : players) {
                if (p.spectator()) continue;
                double distance = distance(p);
                if (distance < best) {
                    best = distance;
                    nearest = p;
                }
            }
            following = nearest != null && !nearest.dead() ? nearest : null;
        }
        if (following == null) return;
        Vec3 where = following.feet();
        double dx = where.x() - position.x(), dy = where.y() + (double) following.eyes() / 2 - position.y(),
                dz = where.z() - position.z();
        double power = 1 - Math.sqrt(dx * dx + dy * dy + dz * dz) / 8;
        var direction = FluidCurrents.normalize(new Vec3(dx, dy, dz));
        double pull = power * power * .1;
        velocity = new Vec3(velocity.x() + direction.x() * pull, velocity.y() + direction.y() * pull, velocity.z() + direction.z() * pull);
    }

    private static boolean sameObject(Player a, Player b) { return a.id() == b.id() && a.object() == b.object(); }
    private double distance(Player player) {
        Vec3 p = player.feet();
        double x = p.x() - position.x(), y = p.y() - position.y(), z = p.z() - position.z();
        return x * x + y * y + z * z;
    }

    public boolean canMerge(int matchId, int matchValue) {
        return !removed && (id - matchId) % 40 == 0 && value == matchValue;
    }

    public boolean takeIn(ExperienceOrb other) {
        if (other.id == id || !other.canMerge(id, value) || removed) return false;
        count += other.count;
        age = Math.min(age, other.age);
        other.removed = true;
        return true;
    }

    public boolean mergeAward(int matchId, int matchValue) {
        if (!canMerge(matchId, matchValue)) return false;
        count++;
        age = 0;
        return true;
    }

    public boolean hurt(float amount, boolean invulnerable, boolean bypassesInvulnerability, boolean creative) {
        if (removed || (invulnerable && !bypassesInvulnerability && !creative)) return false;
        velocityDirty = true;
        health = (int) ((float) health - amount);
        if (health <= 0) removed = true;
        return true;
    }

    /** Terminal native baseTick fire damage after a qualified current
     * no-lava observation of an already admitted one-health orb. There
     * is no splash, burn voice, damage event, follower or merge target.
     * Removed bodies cannot publish a surviving pose. */
    public void nativeTerminalBurnDeparture(){
        if(removed||health!=1)throw new IllegalStateException("unproved terminal orb burn");
        ++ticks;
        if(!hurt(1F,false,false,false)||!removed)throw new IllegalStateException("orb terminal burn changed");
        // Native tick_rest still advances age on the retiring body; its
        // final pose is never exposed or persisted by this owner.
        ++age;
    }

    /** The native inside-lava receipt owns exactly one LavaHurt and the
     * orb's own burn voice draw, even when that hurt removes the orb. */
    public java.util.Optional<Float> nativeLavaHurt(boolean silent){
        if(bodyRandom==null)throw new IllegalStateException("missing exact orb body source");
        if(!hurt(4F,false,false,false)||silent)return java.util.Optional.empty();
        return java.util.Optional.of(2F+bodyRandom.nextFloat()*.4F);
    }

    public Saved saveFields() { return new Saved((short) health, (short) age, (short) value, count); }

    public void restoreFields(Saved data) {
        health = data.health();
        age = data.age();
        if (value != data.value()) { value = data.value(); valueDirty = true; }
        count = data.count() > 0 ? data.count() : 1;
    }

    /** Reads the saved position and motion only; the shared body/identity loader remains separate. */
    public boolean restoreMotionFields(CompoundTag entity) {
        var fields = entity.children();
        Vec3 p = vector(fields.get("Pos"));
        var loaded = new Vec3(Math.clamp(p.x(), -30000512.0, 30000512.0),
                Math.clamp(p.y(), -20000000.0, 20000000.0), Math.clamp(p.z(), -30000512.0, 30000512.0));
        if (!Double.isFinite(loaded.x()) || !Double.isFinite(loaded.y()) || !Double.isFinite(loaded.z())) return false;
        var v = vector(fields.get("Motion"));
        position = loaded;
        velocity = new Vec3(limitMotion(v.x()), limitMotion(v.y()), limitMotion(v.z()));
        syncRequired = true;
        return true;
    }

    /** Updates the two movement fields in the caller's existing entity record. */
    public void saveMotionFields(Map<String, Tag> entity) {
        entity.put("Pos", vectorTag(position));
        entity.put("Motion", vectorTag(velocity));
    }

    private static double limitMotion(double value) { return Math.abs(value) > 10 ? 0 : value; }

    private static ListTag vectorTag(Vec3 v) {
        return new ListTag(6, List.of(new DoubleTag(v.x()), new DoubleTag(v.y()), new DoubleTag(v.z())));
    }

    private static Vec3 vector(Tag tag) {
        switch (tag) {
            case IntArrayTag array -> {
                var values = array.value();
                if (values.length >= 3) return new Vec3(values[0], values[1], values[2]);
            }
            case LongArrayTag array -> {
                var values = array.value();
                if (values.length >= 3) return new Vec3(values[0], values[1], values[2]);
            }
            case ByteArrayTag array -> {
                var values = array.value();
                if (values.length >= 3) return new Vec3(values[0], values[1], values[2]);
            }
            case ListTag list -> {
                var values = new double[3];
                int found = 0;
                for (Tag child : list.elements()) {
                    if (child instanceof CompoundTag compound && compound.children().size() == 1
                            && compound.children().containsKey("")) child = compound.children().get("");
                    Double value = switch (child) {
                        case ByteTag n -> (double) n.value();
                        case ShortTag n -> (double) n.value();
                        case IntTag n -> (double) n.value();
                        case LongTag n -> (double) n.value();
                        case FloatTag n -> (double) n.value() + 0.0;
                        case DoubleTag n -> n.value() + 0.0;
                        default -> null;
                    };
                    if (value != null) {
                        values[found++] = value;
                        if (found == 3) return new Vec3(values[0], values[1], values[2]);
                    }
                }
            }
            case null, default -> {}
        }
        return new Vec3(0, 0, 0);
    }

    /** The orb's own NBT plus its gravity flag. The caller supplies the rest of the entity body. */
    public void saveTickFields(Map<String, Tag> entity) {
        if (noGravity) entity.put("NoGravity", new ByteTag((byte) 1));
        else entity.remove("NoGravity");
        var fields = saveFields();
        entity.put("Health", new ShortTag(fields.health()));
        entity.put("Age", new ShortTag(fields.age()));
        entity.put("Value", new ShortTag(fields.value()));
        entity.put("Count", new IntTag(fields.count()));
    }

    /** Restores tick state onto an orb whose position and velocity are managed by the caller. */
    public void restoreTickFields(CompoundTag entity) {
        var fields = entity.children();
        noGravity = EntityNumbers.byteOr(fields.get("NoGravity"), 0) != 0;
        restoreFields(new Saved(EntityNumbers.shortOr(fields.get("Health"), 5),
                EntityNumbers.shortOr(fields.get("Age"), 0),
                EntityNumbers.shortOr(fields.get("Value"), 0),
                EntityNumbers.intOr(fields.get("Count"), 1)));
    }

    public static int denomination(int remaining) {
        for (int size : DENOMINATIONS) if (remaining >= size) return size;
        return 1;
    }

    public static List<Integer> split(int amount) {
        List<Integer> values = new ArrayList<>();
        for (int left = amount; left > 0;) {
            int v = denomination(left);
            values.add(v);
            left -= v;
        }
        return List.copyOf(values);
    }
}
