package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.game.AuthoritativeMovement.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

/** Contact in the actual player hurt owner, with a real held and saved resident. */
public final class StockSlimeContactOwnerTest {
    private static final UUID PEER=new UUID(99,101);
    private static AuthoritativeMovement player(Vec3 at,Mode mode){
        var shape=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot state,Aabb area,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot state,BlockPos p){return true;}
        };
        var motion=new AuthoritativeMovement(new MovementCollisionWorld(shape),at,new Angles(0,0));
        motion.profile(new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));motion.markLoaded();
        var zero=new Vec3(0,0,0);
        motion.updatePhysics(new Physics(at,zero,true,false,false,false,null,false));return motion;
    }
    private static void exercise(Path root,int size,int difficulty,boolean silent,boolean active,
                                 Mode mode,double gap,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var f=new LinkedHashMap<>(row(size,true,silent).children());
        if(active)f.remove("NoAI");
        f.put("Motion",vec(new Vec3(0,0,0)));f.put("wasOnGround",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(C,List.of(new CompoundTag(f)),0,()->{});
        var log=new ArrayList<ResidentIdleAmbient.Sound>();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(C).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
            owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
            owner.bindResidentIdleAmbient(log::add);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
            eq(owner.mobViews().size(),1);
            eq(physics.stockSlimeContactListed(C),true);
            var mob=owner.mobViews().getFirst();
            var at=new Vec3(mob.position().x()+(.52F*size)/2+.3F+gap,mob.position().y(),mob.position().z());
            var motion=player(at,mode);
            owner.followSnowballs(PEER,100,motion.snapshot(),-1,-1);
            var damage=new LiveMobDamage();damage.bindPlayer(PEER);
            var vitals=new StockPlayVitals(null);var inventory=new StockPlayInventoryOwner(null,0,()->true);
            inventory.ingress().attach();
            var rng=owner.bodyRandomState(ID).orElseThrow();var oracle=WorldgenRandom.Legacy.fromState(rng);
            boolean accepted=active&&size>1&&difficulty!=0&&mode==Mode.SURVIVAL&&gap>0&&gap<.8;
            float firstPitch=accepted?(oracle.nextFloat()-oracle.nextFloat())*.2F+1F:0;
            var packets=damage.tick(owner,motion,vitals,inventory,registry,100,difficulty,true,p->{});
            float amount=accepted?(difficulty==1?Math.min(size/2F+1,size):difficulty==3?size*1.5F:size):0;
            eq(vitals.health(),20F-amount);
            eq(packets.isEmpty(),!accepted);
            eq(owner.bodyRandomState(ID).orElseThrow(),oracle.snapshot());
            eq(log.size(),accepted&&!silent?1:0);
            if(accepted&&!silent){
                var sound=log.getFirst();eq(sound.kind().name(),"minecraft:entity.slime.attack");
                eq(Float.floatToRawIntBits(sound.pitch()),Float.floatToRawIntBits(firstPitch));
                eq(sound.at(),mob.position());eq(sound.kind().volume(),1F);
            }
            // A repeated player turn during the hurt cooldown, unlike an
            // AI-interval attack, attempts contact but must not consume pitch.
            eq(damage.tick(owner,motion,vitals,inventory,registry,100,difficulty,true,p->{}).isEmpty(),true);
            eq(vitals.health(),20F-amount);eq(owner.bodyRandomState(ID).orElseThrow(),oracle.snapshot());
            owner.flush(1,()->{});
            var saved=new ItemEntityAnvil(root).read(C).entities().getFirst();
            eq(saved.children().get("Pos"),vec(mob.position()));
            eq(saved.children().get("Health"),new FloatTag(size*size));
            eq(owner.mobViews().size(),1);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("slime-touch");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        int runs=0;
        try{
            for(int size:List.of(2,4))for(int difficulty:List.of(1,2,3))for(boolean silent:List.of(false,true))
                exercise(root.resolve("touch"+runs++),size,difficulty,silent,true,Mode.SURVIVAL,.35,registry);
            exercise(root.resolve("touch"+runs++),1,2,false,true,Mode.SURVIVAL,.35,registry);
            exercise(root.resolve("touch"+runs++),2,2,false,false,Mode.SURVIVAL,.35,registry);
            exercise(root.resolve("touch"+runs++),2,2,false,true,Mode.CREATIVE,.35,registry);
            exercise(root.resolve("touch"+runs++),2,2,false,true,Mode.SPECTATOR,.35,registry);
            exercise(root.resolve("touch"+runs++),2,2,false,true,Mode.SURVIVAL,-.15,registry);
            exercise(root.resolve("touch"+runs++),2,2,false,true,Mode.SURVIVAL,.9,registry);
            exercise(root.resolve("touch"+runs++),2,0,false,true,Mode.SURVIVAL,.35,registry);
        }finally{try(var s=Files.walk(root)){for(var p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println(runs+" stock slime player-touch cuts: 12 accepted, 26 cooldown/refusal rows; physical records and body draws matched");
    }
}
