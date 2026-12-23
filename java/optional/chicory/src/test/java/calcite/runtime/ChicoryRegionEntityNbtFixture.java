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
    public static void run()throws Exception {
        var root=Files.createTempDirectory("wasm-region-entity-");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/region-entity-nbt.hex")).replaceAll("\\s",""));
        var store=new ItemEntityAnvil(root);var ids=new AtomicInteger();
        var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(ID),
                "Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))),"NoAI",new ByteTag((byte)1),"Health",new FloatTag(10)));
        var dropId=new UUID(29,2);
        var drop=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(dropId),
                "Pos",row.children().get("Pos"),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(2)))));
        store.initializeIfAbsent(CHUNK,List.of(row,drop),0,()->{});
        var items=new LiveItemEntities(new World(),store,ids::incrementAndGet,UUID::randomUUID);
        items.activate(CHUNK);
        var identity=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,3,1).raw(),"reader",new UUID(0,3));
        var player=new CalciteV1PlayerView.Player(identity,WORLD,1,65,1,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,1,0,0,"",false);
        var region=CalciteV1AdmissionView.Region.forOwner(1,WORLD);
        var dir=new CalciteV1PlayerView(List.of(player),List.of(),null,List.of(),null,null,raw->{
            if(raw==CalciteV1.Handle.make(2,3,1).raw())return new CalciteV1PlayerView.EntityLoan(1,WORLD,
                    new CalciteV1EntitySnapshot(raw,StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:player"),
                            identity.uuid(),1,65,1,0,0,0,0,0,20,192));
            if(raw==ENTITY||raw==ENTITY+1){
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
            host.start(0);
            check(host.interactEntity(region,dir,identity.handle(),ENTITY,0,1));
            var target=items.mobTarget(1).orElseThrow();
            Objects.requireNonNull(items.prepareMobStrike(target,3,new Vec3(3,65,.5),identity.uuid())).run();
            check(host.interactEntity(region,dir,identity.handle(),ENTITY,0,2));
            check(host.listensForPistons());
            ChicoryPistonWorldFixture.run(plan->host.pistonMove(region,dir,plan,3));
            var compound=items.pluginEntityNbt(1,ID);
            check(!compound.children().containsKey("id")&&compound.children().get("Health").equals(new FloatTag(7)));
            check(items.pluginEntityNbt(1,new UUID(4,7))==null);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory region entity NBT: player then ID-sorted pig/item, inclusive box edges, owner gates, live Anvil NBT and damage during a cancellable scheduled piston move");
    }
}
