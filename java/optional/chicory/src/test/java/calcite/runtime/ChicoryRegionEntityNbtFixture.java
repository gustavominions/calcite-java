package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChicoryRegionEntityNbtFixture {
    private static final UUID ID=new UUID(29,1);
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(.5,65,.5),ZERO=new Vec3(0,0,0);
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw(),ENTITY=CalciteV1.Handle.make(2,0x80000001L,1).raw();
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CalciteV1EntitySnapshot snapshot(LiveItemEntities.EntityState state){
        var p=state.position();var v=state.velocity();int type=StatisticRegistry.VANILLA_26_4_1.entityTypeId(state.type());
        return new CalciteV1EntitySnapshot(ENTITY+state.entity()-1,type,state.uuid(),p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),
                state.yaw(),state.pitch(),state.health(),state.flags());
    }
    private static void checkReceipts(Path path,LiveItemEntities items)throws Exception{
        var found=new HashMap<String,CompoundTag>();
        try(var in=new java.io.DataInputStream(Files.newInputStream(path))){
            check(in.readInt()==0x434a5031&&in.readInt()==6);
            for(int i=0;i<6;i++){
                check(in.readUnsignedByte()==0);in.readUTF();String key=in.readUTF();
                byte[] bytes=in.readNBytes(in.readInt());
                found.put(key,(CompoundTag)calcite.wire.NbtCodec.readNetwork(bytes));
            }
            check(in.read()==-1);
        }
        int id=3;
        for(var name:List.of("orb","rocket","snow","fireball")){
            UUID expected=new UUID(29,id);
            var saved=found.get(name);
            check(saved.equals(items.pluginEntityNbt(id,expected))&&!saved.children().containsKey("id"));
            check(saved.children().get("UUID").equals(LiveItemEntities.uuidTag(expected)));
            check(items.pluginEntityNbt(id,new UUID(29,id+1))==null);
            id++;
        }
        check(found.get("orb").children().get("Value").equals(new ShortTag((short)3)));
        check(found.get("rocket").children().get("Life").equals(new IntTag(6)));
        check(found.get("snow").children().get("Owner").equals(LiveItemEntities.uuidTag(ID)));
        check(found.get("fireball").children().get("acceleration_power").equals(new DoubleTag(.1)));
        for(var name:List.of("ext","ret")){
            boolean extending=name.equals("ext");
            var fields=found.get(name).children();
            check(fields.keySet().equals(Set.of("world","pos","extending","blocks","destinations","states","destroyed")));
            check(fields.get("world").equals(new LongTag(WORLD))&&fields.get("pos").equals(new IntArrayTag(new int[]{3,64,3})));
            check(fields.get("extending").equals(new ByteTag((byte)(extending?1:0))));
            check(fields.get("blocks").equals(extending?new ListTag(11,List.of(new IntArrayTag(new int[]{4,64,3}))):new ListTag(0,List.of())));
            check(fields.get("destinations").equals(extending?new ListTag(11,List.of(new IntArrayTag(new int[]{5,64,3}))):new ListTag(0,List.of())));
            check(fields.get("states").equals(new IntArrayTag(extending?new int[]{VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"))}:new int[0])));
            check(fields.get("destroyed").equals(new ListTag(0,List.of())));
        }
    }
    public static void run()throws Exception {
        var root=Files.createTempDirectory("wasm-region-entity-");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/region-entity-nbt.hex")).replaceAll("\\s",""));
        var store=new ItemEntityAnvil(root);var ids=new AtomicInteger();
        var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(ID),
                "Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))),"NoAI",new ByteTag((byte)1),"Health",new FloatTag(10)));
        var dropId=new UUID(29,2);
        var drop=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(dropId),
                "Pos",row.children().get("Pos"),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(2)))));
        var residents=new ArrayList<CompoundTag>(List.of(row,drop));
        for(var type:List.of("experience_orb","firework_rocket","snowball","small_fireball")){
            var nbt=new HashMap<String,Tag>();
            nbt.put("id",new StringTag("minecraft:"+type));
            nbt.put("UUID",LiveItemEntities.uuidTag(new UUID(29,residents.size()+1)));
            nbt.put("Pos",new ListTag(6,List.of(new DoubleTag(12.5),new DoubleTag(65),new DoubleTag(12.5))));
            nbt.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
            nbt.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
            switch(type){
                case "experience_orb"->{nbt.put("Value",new ShortTag((short)3));nbt.put("Health",new ShortTag((short)5));}
                case "firework_rocket"->{
                    nbt.put("FireworksItem",new CompoundTag(Map.of("id",new StringTag("minecraft:firework_rocket"),"count",new IntTag(1))));
                    nbt.put("Life",new IntTag(5));nbt.put("LifeTime",new IntTag(20));
                }
                case "snowball"->{
                    nbt.put("Owner",LiveItemEntities.uuidTag(ID));
                    nbt.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"count",new IntTag(1))));
                }
                case "small_fireball"->{nbt.put("Owner",LiveItemEntities.uuidTag(ID));nbt.put("acceleration_power",new DoubleTag(.1));}
            }
            residents.add(new CompoundTag(nbt));
        }
        store.initializeIfAbsent(CHUNK,residents,0,()->{});
        var items=new LiveItemEntities(new World(),store,ids::incrementAndGet,UUID::randomUUID);
        items.activate(CHUNK);
        var identity=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,3,1).raw(),"reader",new UUID(0,3));
        var player=new CalciteV1PlayerView.Player(identity,WORLD,1,65,1,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,1,0,0,"",false);
        var region=CalciteV1AdmissionView.Region.forOwner(1,WORLD);
        var dir=new CalciteV1PlayerView(List.of(player),List.of(),null,List.of(),null,null,raw->{
            if(raw==CalciteV1.Handle.make(2,3,1).raw())return new CalciteV1PlayerView.EntityLoan(1,WORLD,
                    new CalciteV1EntitySnapshot(raw,StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:player"),
                            identity.uuid(),1,65,1,0,0,0,0,0,20,192));
            if(raw>=ENTITY&&raw<ENTITY+6){
                int id=(int)(raw-ENTITY+1);var state=items.entityState(id).orElseThrow();
                return new CalciteV1PlayerView.EntityLoan(1,WORLD,snapshot(state),()->items.pluginEntityNbt(id,state.uuid()));
            }
            if(raw==ENTITY+99)return new CalciteV1PlayerView.EntityLoan(2,WORLD,snapshot(items.entityState(1).orElseThrow()),
                    ()->{throw new AssertionError("foreign read");});
            return null;
        },(w,box)->{
            check(w==WORLD);
            return items.pluginEntities(p->box.contains(p.x(),p.y(),p.z())).stream().map(ChicoryRegionEntityNbtFixture::snapshot).toList();
        });
        var worldDirectory=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,WORLD,"minecraft:overworld"),
                new CalciteV1WorldView.Entry(1,WORLD+1,"minecraft:the_end")),Map.of(),null);
        try(var records=new CalciteV1DataService(root.resolve("data"),new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),
                records,new CalciteV1GlobalTaskService(4),null,null,new CalciteV1WorldBlocks(h->null,()->worldDirectory),null,null,null,null))){
            check(host.loadTrusted("reader",1,1,ChicoryEndpoint.module("reader",wasm),0).status()==0);
            check(CalciteV1Catalog.ABI_MINOR==1);
            var receiptWasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/piston-committed.hex")).replaceAll("\\s",""));
            check(host.loadTrusted("receipt",17,1,ChicoryEndpoint.module("receipt",receiptWasm),0).status()==0);
            host.start(0);
            check(host.interactEntity(region,dir,identity.handle(),ENTITY,0,1));
            var target=items.mobTarget(1).orElseThrow();
            Objects.requireNonNull(items.prepareMobStrike(target,3,new Vec3(3,65,.5),identity.uuid())).run();
            check(host.interactEntity(region,dir,identity.handle(),ENTITY,0,2));
            check(host.listensForPistons());
            check(host.observesPistons());
            ChicoryPistonWorldFixture.run(plan->host.pistonMove(region,dir,plan,3),
                    receipt->{
                        host.pistonCommitted(region,dir,receipt,3);
                        if(receipt.extending())try{items.tick(List.of(CHUNK),4,2);}
                        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                    });
            records.flush();
            checkReceipts(root.resolve("data/receipt/records-v1.bin"),items);
            var compound=items.pluginEntityNbt(1,ID);
            check(!compound.children().containsKey("id")&&compound.children().get("Health").equals(new FloatTag(7)));
            check(items.pluginEntityNbt(1,new UUID(4,7))==null);
            items.flush(1,()->{});items.unload(CHUNK);
            for(int i=1;i<=6;i++)check(items.entityState(i).isEmpty()&&items.pluginEntityNbt(i,new UUID(29,i))==null);
            items.activate(CHUNK);
            for(int i=1;i<=6;i++)check(items.entityState(i).isEmpty()&&items.pluginEntityNbt(i,new UUID(29,i))==null);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory region entity NBT: player then ID-sorted live families, inclusive box edges, owner gates, live Anvil NBT and damage during cancellable scheduled motion and noncancellable committed extension/retraction");
    }
}
