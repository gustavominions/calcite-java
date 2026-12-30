package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.util.*;

public final class CalciteV1InventoryWriteTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static byte[] padded(int bytes)throws Exception{
        var tags=new LinkedHashMap<String,Tag>();tags.put("id",new StringTag("minecraft:stone"));
        tags.put("padding",new ByteArrayTag(new byte[0]));int n=NbtCodec.writeNetwork(new CompoundTag(tags)).length;
        tags.put("padding",new ByteArrayTag(new byte[bytes-n]));return NbtCodec.writeNetwork(new CompoundTag(tags));
    }
    private static CalciteV1HostServices.Argument arg(long value){return new CalciteV1HostServices.Argument("",value,new byte[0]);}
    private static CalciteV1HostServices.Argument data(byte[] value){return new CalciteV1HostServices.Argument("bytes",0,value);}
    public static void main(String[] ignored)throws Exception {
        long raw=CalciteV1.Handle.make(1,1,1).raw(),world=CalciteV1.Handle.make(3,0,1).raw();
        var p=new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(raw,"inventory",new UUID(28,1)),world,0,64,0,0,0,
                new CalciteV1PlayerView.WireName(new byte[0],0),0,3,0,0,"",false);
        var directory=new CalciteV1PlayerView(List.of(p),List.of(),null,List.of(),null,null);
        var scope=new CalciteV1AdmissionView(CalciteV1AdmissionView.Region.forOwner(3,world),null);
        var context=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,1),5,1);
        var owner=new PreparedCohortService.PluginPlayers(){
            public Optional<PreparedCohortService.PluginInventoryWriter> inventoryWriter(UUID id){return Optional.of(slots->{throw new AssertionError("rolled back");});}
            public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID id){return Optional.of(Collections.nCopies(41,Optional.empty()));}
            public Optional<PlayJoinPackets.Abilities> abilities(UUID p){throw new AssertionError();}
            public boolean mode(UUID p,PlayJoinPackets.GameMode m){throw new AssertionError();}
            public boolean abilities(UUID p,PlayJoinPackets.Abilities a){throw new AssertionError();}
        };
        var service=new CalciteV1PlayerControls(()->owner);
        for(int extra=0;extra<2;extra++)try(var tx=service.begin("writer",context,null,directory,scope)){
            var grant=tx.invoke(37,List.of(arg(raw)));check(grant.status()==0);
            var h=arg(ByteBuffer.wrap(grant.bytes()).order(ByteOrder.LITTLE_ENDIAN).getLong());
            var invalidSlot=List.of(h,arg(41),data(new byte[0]));check(tx.invoke(70,invalidSlot).status()==-1);
            // A valid general stack that this stock owner cannot safely save must never be accepted.
            var tooMany=NbtCodec.writeNetwork(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(65))));
            check(tx.invoke(70,List.of(h,arg(0),data(tooMany))).status()==CalciteV1.UNSUPPORTED);
            // A valid server-owned named stock trim is still not admitted by
            // this guest NBT write, directly or inside a bundle.
            var trim=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_chestplate"),"count",new IntTag(1),
                    "components",new CompoundTag(Map.of("minecraft:trim",new CompoundTag(Map.of(
                            "material",new StringTag("minecraft:diamond"),"pattern",new StringTag("minecraft:coast")))))));
            var nested=new CompoundTag(Map.of("id",new StringTag("minecraft:bundle"),"count",new IntTag(1),
                    "components",new CompoundTag(Map.of("minecraft:bundle_contents",new ListTag(10,List.of(trim))))));
            for(var foreign:List.of(trim,nested))
                check(tx.invoke(70,List.of(h,arg(0),data(NbtCodec.writeNetwork(foreign)))).status()==CalciteV1.UNSUPPORTED);
            var args=List.of(h,arg(0),data(padded((1<<20)-256+extra)));
            for(int i=0;i<8-extra;i++)check(tx.invoke(70,args).status()==0);
            check(tx.invoke(70,args).status()==-15);tx.finish(false);
        }
        System.out.println("Stock inventory: exact per-write budget, duplicate slot charges, save bound and rollback");
    }
}
