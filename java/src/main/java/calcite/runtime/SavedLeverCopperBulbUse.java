package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Mining;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.View;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.SavedLightingWorld;
import calcite.world.SavedLightingWorld.Edit;
import calcite.world.SavedLightingWorld.Replacement;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/** Opt-in one north-facing floor lever and one bare copper bulb immediately east of it. */
public final class SavedLeverCopperBulbUse {
    private static final int STONE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private static final int[] LEVERS = {
            state("lever", Map.of("face","floor","facing","north","powered","false")),
            state("lever", Map.of("face","floor","facing","north","powered","true")) };
    private static final int[][] BULBS = new int[2][2];
    static {
        for (int powered=0; powered<2; powered++) for (int lit=0; lit<2; lit++)
            BULBS[powered][lit]=state("copper_bulb",Map.of("lit",Boolean.toString(lit==1),"powered",Boolean.toString(powered==1)));
    }

    public record Sound(String name, BlockPos position, float volume, float pitch) {}
    /** Feedback receipts only. Sounds include the clicking player. The lever event has no source entity. */
    public record Toggle(List<Edit> edits, Optional<Sound> bulbSound, Sound leverSound,
                         String leverEvent, List<BlockPos> leverNoticeOrigins) {
        public Toggle { edits=List.copyOf(edits);leverNoticeOrigins=List.copyOf(leverNoticeOrigins); }
    }

    private final Thread owner=Thread.currentThread();
    private final SavedLightingWorld world;
    private final UUID actor;
    private final int dimension;
    private final Set<BlockPos> allowedLevers;
    private final Function<Hand,Stack> trustedHeld;
    private final Predicate<BlockPos> editableHere;

    public SavedLeverCopperBulbUse(SavedLightingWorld world, UUID verifiedActor, int dimension,
                                  Set<BlockPos> editableLevers, Function<Hand,Stack> trustedHeld, Predicate<BlockPos> editableHere) {
        this.world=Objects.requireNonNull(world);
        this.actor=Objects.requireNonNull(verifiedActor);
        this.trustedHeld=Objects.requireNonNull(trustedHeld);
        this.editableHere=Objects.requireNonNull(editableHere);
        if (dimension<0 || editableLevers.isEmpty() || editableLevers.size()>64)
            throw new IllegalArgumentException("bad saved redstone owner configuration");
        this.dimension=dimension;
        this.allowedLevers=Set.copyOf(editableLevers);
    }

    /** Use the actual current world and hand on the admitted owner, not client geometry or state. */
    public Optional<Toggle> use(UUID authenticated, Interaction<Stack> click, View live) {
        if (Thread.currentThread()!=owner) throw new IllegalStateException("saved redstone owner thread");
        if (!actor.equals(authenticated) || click.player().mode()!=Mode.SURVIVAL || live.mode()!=Mode.SURVIVAL
                || !live.loaded() || live.awaiting() || live.dimension()!=dimension || click.hit().dimension()!=dimension
                || click.hit().hand()!=Hand.MAIN || click.suppressed() || click.held()!=null || click.offhand()!=null
                || trustedHeld.apply(Hand.MAIN)!=null || trustedHeld.apply(Hand.OFF)!=null
                || !(live.blockRange()>0 && live.blockRange()<=6) || !(live.scale()>0 && live.scale()<=2)
                || !Mining.blockInReach(click.hit().pos(),live.feet(),live.pose(),live.scale(),live.blockRange(),1))
            return Optional.empty();
        var lever=new BlockPos(click.hit().pos().x(),click.hit().pos().y(),click.hit().pos().z());
        if (!allowedLevers.contains(lever) || !lever.equals(BlockPos.unpack(lever.pack()))) return Optional.empty();
        int before=click.state(), oldPower=before==LEVERS[0]?0:before==LEVERS[1]?1:-1;
        if (oldPower<0) return Optional.empty();
        var bulb=offset(lever,1,0,0);
        var support=offset(lever,0,-1,0);
        if (!editableHere.test(lever) || !editableHere.test(bulb)) return Optional.empty();
        int oldBulb;
        try {
            if (world.blockState(lever)!=before) return Optional.empty();
            oldBulb=world.blockState(bulb);
            // Refuse other conductors, sources, comparator reads, receivers, and unloaded scope.
            // Only the known floor support is solid besides the two occupants.
            for (int y=-2;y<=2;y++) for (int z=-2;z<=2;z++) for (int x=-2;x<=3;x++) {
                var p=offset(lever,x,y,z);
                if (p.equals(lever) || p.equals(bulb)) continue;
                if (world.blockState(p)!=(p.equals(support)?STONE:0)) return Optional.empty();
            }
        } catch (IllegalArgumentException outsideCohort) { return Optional.empty(); }
        int oldLit=oldBulb==BULBS[oldPower][0]?0:oldBulb==BULBS[oldPower][1]?1:-1;
        if (oldLit<0) return Optional.empty(); // Refuse a pre-existing inconsistent stored input.
        int power=1-oldPower;
        int lit=power==1?1-oldLit:oldLit;
        var committed=world.replaceCoupled(new Replacement(lever,before,LEVERS[power]),
                new Replacement(bulb,oldBulb,BULBS[power][lit]));
        if (committed.isEmpty()) return Optional.empty();
        var bulbSound=power==0?Optional.<Sound>empty():Optional.of(new Sound(
                lit==1?"minecraft:block.copper_bulb.turn_on":"minecraft:block.copper_bulb.turn_off",bulb,1,1));
        return Optional.of(new Toggle(committed.get(),bulbSound,
                new Sound("minecraft:block.lever.click",lever,.3f,power==1?.6f:.5f),
                power==1?"minecraft:block_activate":"minecraft:block_deactivate",List.of(lever,support)));
    }

    private static BlockPos offset(BlockPos p,int x,int y,int z) { return new BlockPos(p.x()+x,p.y()+y,p.z()+z); }

    private static int state(String block,Map<String,String> properties) {
        var tags=new java.util.HashMap<String,calcite.wire.NbtCodec.Tag>();
        properties.forEach((name,value)->tags.put(name,new StringTag(value)));
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:"+block),"properties",new CompoundTag(tags))));
    }
}
