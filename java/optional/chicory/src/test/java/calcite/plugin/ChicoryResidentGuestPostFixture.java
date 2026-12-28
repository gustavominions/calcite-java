package calcite.plugin;
import calcite.game.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The stock entity owner admits actual physical saved bodies, withdraws the column and reopens it. */
public final class ChicoryResidentGuestPostFixture {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final UUID PIG=new UUID(1798,1),ITEM=new UUID(1798,2);
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw(),PLAYER=CalciteV1.Handle.make(1,1,1).raw();
    private static final Vec3 AT=new Vec3(1.5,65,1.5),ZERO=new Vec3(0,0,0);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static long raw(int entity){return CalciteV1.Handle.make(2,0x8000_0000L|entity,1).raw();}
    private static IntArrayTag uuid(UUID u){
        return new IntArrayTag(new int[]{(int)(u.getMostSignificantBits()>>>32),(int)u.getMostSignificantBits(),
                (int)(u.getLeastSignificantBits()>>>32),(int)u.getLeastSignificantBits()});
    }
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(CHUNK);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CalciteV1PlayerView directory(LiveItemEntities items){
        var identity=new CalciteV1PlayerView.Identity(PLAYER,"reader",new UUID(1798,3));
        var player=new CalciteV1PlayerView.Player(identity,WORLD,1.5,65,1.5,0,0,
                new CalciteV1PlayerView.WireName(new byte[0],0),0,0,0,0,"",false);
        return new CalciteV1PlayerView(List.of(player),List.of(),null,List.of(),null,null,raw->{
            var h=new CalciteV1.Handle(raw);
            if(!h.isKind(2)||h.index()<0x8000_0000L||h.generation()!=1)return null;
            var id=(int)(h.index()&0x7fff_ffffL);var current=items.entityState(id).orElse(null);
            if(current==null)return null;
            var p=current.position();var v=current.velocity();
            var snapshot=new CalciteV1EntitySnapshot(raw,StatisticRegistry.VANILLA_26_4_1.entityTypeId(current.type()),current.uuid(),
                    p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),current.yaw(),current.pitch(),current.health(),current.flags());
            return new CalciteV1PlayerView.EntityLoan(0,WORLD,snapshot,()->items.pluginEntityNbt(id,current.uuid()));
        });
    }
    private record Delivery(long channel,byte[] bytes){}
    public static void main(String[] args)throws Exception{
        byte[] wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/resident-post.hex")).replaceAll("\\s",""));
        Path root=Files.createTempDirectory("resident-guest-post");
        var seen=new ArrayList<Delivery>();var underlying=ChicoryEndpoint.module("residents",wasm);
        CalciteV1PluginRuntime.Factory monitor=()->{
            var guest=underlying.open();
            return new CalciteV1PluginRuntime.Module(){
                public int abiVersion()throws Exception{return guest.abiVersion();}
                public boolean bind()throws Exception{return guest.bind();}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onLoad(t,core);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int len,CalciteV1Core core)throws Exception{
                    int status=guest.onCall(t,kind,target,len,core);
                    if(kind==3){check(status==0&&t.scope()==1,"plain held region callback");seen.add(new Delivery(target,core.output()));}
                    return status;
                }
                public int onUnload(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onUnload(t,core);}
                public void close()throws Exception{guest.close();}
            };
        };
        try{
            var store=new ItemEntityAnvil(root);
            var pos=new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z())));
            var pig=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",uuid(PIG),"Pos",pos,
                    "NoAI",new ByteTag((byte)1),"Health",new FloatTag(10)));
            var item=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",uuid(ITEM),"Pos",pos,
                    "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(2)))));
            store.initializeIfAbsent(CHUNK,List.of(pig,item),0,()->{});
            var ids=new AtomicInteger();
            var items=new LiveItemEntities(new World(),store,ids::incrementAndGet,UUID::randomUUID);
            items.activate(CHUNK);
            try(var data=new CalciteV1DataService(root.resolve("data"),new CalciteV1DataService.Owners(){
                public UUID player(long h){return null;}public String world(long h){return null;}
            });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)),null,()->0L)){
                check(host.loadTrusted("residents",1,1,monitor,0).status()==0,"only existing event grant");
                host.start(0);var region=CalciteV1AdmissionView.Region.forOwner(0,WORLD);
                host.interactEntity(region,directory(items),PLAYER,raw(1),0,1);
                host.beginTick(2,2);host.regionalMessages(directory(items),2);host.endTick(2,2);
                check(seen.size()==2,"two delivered");exact(seen,0,items,1);
                host.interactEntity(region,directory(items),PLAYER,raw(1),0,3); // negative return
                host.beginTick(4,4);check(!host.hasRegionalMessages(),"negative callback published no resident messages");host.endTick(4,4);
                host.interactEntity(region,directory(items),PLAYER,raw(1),0,5);
                items.flush(1,()->{});items.unload(CHUNK);items.activate(CHUNK);
                check(items.entityState(1).isEmpty()&&items.entityState(2).isEmpty(),"old identities retired");
                host.beginTick(6,6);host.regionalMessages(directory(items),6);host.endTick(6,6);
                check(seen.size()==2,"old queued receipts cannot retarget even same UUID after cold reopen");
                host.interactEntity(region,directory(items),PLAYER,raw(3),0,7);
                host.beginTick(8,8);host.regionalMessages(directory(items),8);host.endTick(8,8);
                check(seen.size()==4,"fresh actual resident handles receive");exact(seen,2,items,3);
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual Chicory resident Post receipts, two physical bodies, negative rollback, cold withdrawal/reopen new handles, live exact NBT");
    }
    private static void exact(List<Delivery> all,int offset,LiveItemEntities items,int first)throws Exception{
        for(int i=0;i<2;i++){
            var d=all.get(offset+i);var b=ByteBuffer.wrap(d.bytes()).order(ByteOrder.LITTLE_ENDIAN);
            var state=items.entityState(first+i).orElseThrow();long h=raw(first+i);
            check(d.channel()==11+i&&b.getLong()==h,"exact channel/entity");
            b.getLong();var id=new UUID(b.getLong(),b.getLong());
            check(id.equals(state.uuid()),"exact current UUID");
            var nbt=NbtCodec.readNetwork(Arrays.copyOfRange(d.bytes(),96,d.bytes().length));
            check(nbt.equals(items.pluginEntityNbt(first+i,state.uuid())),"actual current owner NBT");
        }
    }
}
