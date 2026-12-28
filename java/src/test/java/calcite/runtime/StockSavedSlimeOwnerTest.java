package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockSavedSlimeOwnerTest {
    static final UUID ID=new UUID(1816,11);
    static final ChunkPos C=new ChunkPos(0,0);
    static final Vec3 POS=new Vec3(8.5,64,8.5), VEL=new Vec3(.0029,.003,-.004);
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    static CompoundTag row(int size,boolean ground,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:slime"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(POS));f.put("Motion",vec(VEL));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Size",new IntTag(size-1));f.put("Health",new FloatTag(size*size));f.put("NoAI",new ByteTag((byte)1));f.put("Invulnerable",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("wasOnGround",new ByteTag((byte)(ground?0:1)));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    static void run(Path root,int size,boolean ground,boolean silent,String reject,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var input=row(size,ground,silent);
        if(reject!=null){
            var f=new LinkedHashMap<>(input.children());
            switch(reject){case "ai" -> {f.remove("NoAI");f.put("NoGravity",new ByteTag((byte)1));}case "damage" -> f.remove("Invulnerable");
                case "attrs" -> f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:scale"),"base",new DoubleTag(3))))));
                case "passenger"->f.put("Passengers",new ListTag(10,List.of(new CompoundTag(Map.of()))));}
            input=new CompoundTag(f);
        }
        new ItemEntityAnvil(root).initializeIfAbsent(C,List.of(input),0,()->{});
        for(int restore=0;restore<2;restore++){
            var disk=new ItemEntityAnvil(root);
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
                level.settleBetweenTicks();level.startWork(C,true);level.startWork(C,false);
                var cells=level.editable(C).orElseThrow().world();
                if(ground){
                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
                }
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
                var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);physics.residentFluids(new LiveFluidCurrents(play,liquids));
                var ids=new AtomicInteger();
                var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();owner.bindResidentIdleAmbient(sounds::add);
                // The ordinary server's saved-root constructor path, not the unrestricted all-body switch.
                owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                owner.activate(C);
                if(reject!=null&&!reject.equals("changed-terrain")){
                    eq(owner.mobViews().size(),0);eq(ids.get(),0);owner.tick(List.of(C),1,0);owner.flush(1,()->{});
                    eq(disk.read(C).entities(),List.of(input));return;
                }
                var first=owner.mobViews().getFirst();eq(first.slimeSize(),size);eq(first.health(),(float)(size*size));
                eq(owner.mobTarget(first.entity()).orElseThrow().box().maxX(),POS.x()+(.52F*size)/2.0);
                if("changed-terrain".equals(reject)){
                    owner.tick(List.of(C),1,2);owner.flush(1,()->{});
                    var before=disk.read(C).entities();
                    cells.setBlock(8,64,8,VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")));
                    owner.tick(List.of(C),2,2);owner.flush(2,()->{});
                    eq(owner.mobViews().size(),0);eq(disk.read(C).entities(),before);
                    eq(owner.bodyRandomState(ID),Optional.empty());return;
                }
                var tracker=new LiveResidentMobTracker(registry);
                var packets=tracker.refresh(owner,POS,10,c->true);
                eq(packets.size(),2);
                var fields=PlayEntityMetadata.read(packets.get(1)).fields();
                var sizeField=new PlayEntityMetadata.Field(18,new PlayEntityMetadata.IntegerField(1,size));
                eq(fields.contains(sizeField),size>1);
                eq(fields.stream().anyMatch(f->f.slot()==16||f.slot()==17),false);
                eq(fields.stream().anyMatch(f->f.slot()==9),size>1);
                eq(fields.size(),1+(silent?1:0)+(size>1?2:0));
                eq(LiveResidentMobs.type("minecraft:slime"),null);
                // java.util.Random independently follows Calx's stock LCG with UUID (2 longs) + constructor yaw.
                var rng=new Random(new RegionCounters.Seeds(155L,0).take(1,0));
                rng.nextLong();rng.nextLong();rng.nextFloat();float pitch=0;
                for(int t=1;t<=128;t++){
                    rng.nextInt(1000);
                    if(restore==0&&ground&&t==1){
                        for(int i=0;i<Math.ceil((double)(.52F*size*2F*16F));i++){rng.nextFloat();rng.nextFloat();}
                        pitch=((rng.nextFloat()-rng.nextFloat())*.2F+1F)/.8F;
                    }
                    owner.tick(List.of(C),t,2);
                }
                eq(sounds.size(),ground&&!silent&&restore==0?1:0);
                if(!sounds.isEmpty()){
                    var heard=sounds.getFirst();eq(heard.kind().name(),size==1?"minecraft:entity.slime.squish_small":"minecraft:entity.slime.squish");
                    eq(heard.kind().source(),PlaySoundPackets.Source.HOSTILE);eq(heard.kind().volume(),.4F*size);eq(heard.pitch(),pitch);
                }
                var state=owner.bodyRandomState(ID).orElseThrow();eq(WorldgenRandom.Legacy.fromState(state).nextLong(),rng.nextLong());
                var view=owner.mobViews().getFirst();eq(view.position(),POS);eq(view.ground(),ground);eq(view.velocity(),new Vec3(0,.003,-.004));
                owner.flush(128,()->{});var saved=disk.read(C).entities().getFirst().children();
                eq(saved.get("Size"),new IntTag(size-1));eq(saved.get("wasOnGround"),new ByteTag((byte)(ground?1:0)));
                eq(saved.get("Motion"),vec(view.velocity()));eq(saved.containsKey("Age"),false);
                if(restore==1){
                    owner.tick(List.of(C),129,0);owner.flush(129,()->{});
                    eq(owner.mobViews().size(),0);eq(disk.read(C).entities().size(),0);
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("saved-slime-");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
            for(int size:new int[]{1,2,3,4})for(boolean ground:new boolean[]{true,false})for(boolean silent:new boolean[]{true,false})
                run(root.resolve(size+"-"+ground+"-"+silent),size,ground,silent,null,registry);
            for(String why:List.of("ai","damage","attrs","passenger","oversize","changed-terrain"))run(root.resolve(why),why.equals("oversize")?5:1,false,false,why,registry);
        }finally{try(var stream=Files.walk(root)){for(var p:stream.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("saved stock slime: 16 physical two-lifetime runs, 4096 body turns, 16 peaceful retirements, 5 untouched refusals and a live terrain withdrawal");
    }
}
