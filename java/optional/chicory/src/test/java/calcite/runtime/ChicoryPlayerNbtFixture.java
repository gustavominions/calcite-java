package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercise lazy entity NBT through the actual cohort's Wasm block placement callback. */
public final class ChicoryPlayerNbtFixture {
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final UUID PLAYER=new UUID(32,1);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("SelectedItem",new StringTag("old")));
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static Stack stack(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static PreparedCohortService.Player player(int n,int entity,String world){
        var p=new Vec3(n,65,1);var zero=new Vec3(0,0,0);
        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
        var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),profile,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(32,n),"p"+n,entity,world,motion,0,20,5,0,20);
    }
    private static void place(CalciteV1CohortRuntime runtime,PreparedCohortService.Player p)throws Exception{
        var result=runtime.blockPlacement(new PreparedCohortService.BlockPlacement(p,new BlockPos(3,65,4),new BlockPos(3,64,4),1,false));
        check(!result.cancelled());
    }
    public static void run()throws Exception {
        var root=Files.createTempDirectory("plugin-nbt-read");
        var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-nbt.hex")).replaceAll("\\s",""));
        var live=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,()->true);
        var reads=new AtomicInteger();
        var stone=stack("stone",3);var diamond=stack("diamond",2);var dirt=stack("dirt",1);
        live.inventory().setMenuSlot(36,stone);live.inventory().setMenuSlot(1,dirt);
        var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("reader",17,1,
                ChicoryEndpoint.module("reader",bytes))),root,(tick,players)->true);
        var sink=new PreparedCohortService.PluginPlayers(){
            public Optional<CompoundTag> playerNbt(UUID id,int entity,String dimension)throws java.io.IOException{
                check(PLAYER.equals(id)&&entity==10&&dimension.equals(OVERWORLD));
                reads.incrementAndGet();
                var image=StockPlayerSlots.write(EMPTY,PreparedWorldPlay.pluginReadInventory(live),live.selected());
                return Optional.of(PreparedWorldPlay.pluginSelectedItem(image,live.held()));
            }
            public Optional<List<Optional<Stack>>> inventory(UUID id){throw new AssertionError("inventory was eagerly borrowed");}
            public Optional<PlayJoinPackets.Abilities> abilities(UUID id){throw new AssertionError();}
            public boolean abilities(UUID id,PlayJoinPackets.Abilities abilities){throw new AssertionError();}
            public boolean mode(UUID id,PlayJoinPackets.GameMode mode){throw new AssertionError();}
        };
        runtime.bindPluginPlayers(sink);
        var a=player(1,10,OVERWORLD);var b=player(2,20,OVERWORLD);var c=player(3,30,NETHER);
        runtime.beforeTick(1);runtime.continuePlaying(1,List.of(a,b,c));
        try{
            place(runtime,a);check(reads.get()==0);
            place(runtime,a);check(reads.get()==1);
            live.inventory().setMenuSlot(36,diamond);
            place(runtime,a);check(reads.get()==2);
            // A reconnect retires the previous identity before packet callbacks can use it again.
            var next=player(1,11,OVERWORLD);runtime.beforeTick(2);runtime.continuePlaying(2,List.of(next,b,c));
            place(runtime,next);check(reads.get()==2);
            check(live.inventory().menuSlot(1).equals(dirt)&&live.held().equals(diamond));
        }finally{runtime.stopped();}
        try{
            var expected=Map.of("second",stone,"third",diamond);
            try(var in=new DataInputStream(Files.newInputStream(root.resolve("reader/records-v1.bin")))){
                check(in.readInt()==0x434a5031&&in.readInt()==2);
                for(int i=0;i<2;i++){
                    check(in.readUnsignedByte()==0);in.readUTF();String key=in.readUTF();
                    var tag=(CompoundTag)NbtCodec.readNetwork(in.readNBytes(in.readInt()));
                    var stack=expected.get(key);check(stack!=null);
                    var saved=StockItemData.toSavedPlay(stack);
                    check(tag.children().get("SelectedItem").equals(saved));
                    var fields=new HashMap<>(saved.children());fields.put("Slot",new ByteTag((byte)0));
                    check(tag.children().get("Inventory").equals(new ListTag(10,List.of(new CompoundTag(fields)))));
                    check(!tag.children().containsKey("id"));
                }
                check(in.read()==-1);
            }
            check(!PreparedWorldPlay.pluginSelectedItem(EMPTY,null).children().containsKey("SelectedItem"));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player NBT: two lazy owner reads, retained result, remote and stale denial, live inventory changes and virtual crafting isolation");
    }
}
