package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.ChunkTickets;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual physical frame/raster shared map holder, guarded by matched managed observations. */
public final class StockPhysicalFrameRasterOwnerTest {
    private static final String END="minecraft:the_end",OVER="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(-1,-1),UNKNOWN=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(-16,64,-16),B=new BlockPos(-15,64,-16);
    private static final int CENTER=-976;
    private static final byte[] BLANK=new byte[16384];
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag row(BlockPos p,int id,int rot){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),
                "rotation",new IntTag(rot),"entity_id",new IntTag(id)));
    }
    private static CompoundTag physical(BlockPos p,int facing,boolean fixed,int serial){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(3301,serial)),
                "Pos",new ListTag(6,List.of(new DoubleTag(p.x()+.5),new DoubleTag(p.y()+.5),new DoubleTag(p.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),"Facing",new ByteTag((byte)facing),
                "Fixed",new ByteTag((byte)(fixed?1:0)),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    private static final class Space implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return p.equals(COLUMN)||p.equals(UNKNOWN);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError();}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 0;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static StockPlayInventoryOwner inv(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int slot)throws Exception{
        var slots=new PlayerInventory<Stack>();
        if(slot>=0)slots.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(1882,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),slots,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static StockLockedMapDelivery.Pose pose(String name,String dimension,double x,double z){
        return new StockLockedMapDelivery.Pose(name,dimension,x,z,0,false,OptionalLong.of(0));
    }
    private static List<Integer> frameRot(PlayMapPackets.Update packet){
        return packet.decorations().orElseThrow().stream().filter(m->m.type()==1).map(m->(int)m.rotation()).toList();
    }
    private static PlayMapPackets.ColorPatch delta(){
        return new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,9,9,0});
    }
    private static void noPixels(List<byte[]> packets,List<Integer> expected)throws IOException{
        for(var wire:packets){
            var p=PlayMapPackets.decode(wire);eq(p.mapId(),7);eq(p.patch().isEmpty(),true);
            if(p.decorations().isPresent())eq(frameRot(p),expected);
        }
        packets.clear();
    }
    private static boolean clearDecorations(List<byte[]> packets,List<Integer> expected)throws IOException{
        boolean shown=false;for(var wire:packets){
            var p=PlayMapPackets.decode(wire);eq(p.patch().isEmpty(),true);
            if(p.decorations().isPresent()){eq(frameRot(p),expected);shown=true;}
        }
        packets.clear();return shown;
    }
    private static void physical(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockEndMapRasterOwnerTest.seedEnd(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));var path=folder.resolve("7.dat");
        var source=new StockMapScaling.MapData(END,CENTER,CENTER,4,true,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),null,new ListTag(10,List.of(row(A,99,180))),null));
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
        byte[] before=Files.readAllBytes(path),after;var journal=Files.createDirectory(root.resolveSibling("physical-raster-rescue"));
        var entities=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/the_end/entities")));
        entities.initializeIfAbsent(COLUMN,List.of(physical(A,4,true,1),physical(B,5,true,2)),1,()->{});
        entities.initializeIfAbsent(UNKNOWN,List.of(physical(new BlockPos(2,64,3),4,false,3)),1,()->{});
        var section=entities.read(COLUMN);var unknownSection=entities.read(UNKNOWN);
        byte[] colors=BLANK.clone();colors[126+127*128]=9;colors[127+126*128]=9;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=world.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            var aInv=inv(saved,maps,root,1,0);var bInv=inv(saved,maps,root,2,9);var otherInv=inv(saved,maps,root,3,-1);
            var aPose=pose("a",END,80,128);var bPose=pose("b",END,8000,8000);
            StockDryMapRaster.Read read=(dim,x,z,s)->dim.equals(END)?level.stockMapPixel(x,z,s):Optional.empty();
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();var otherOut=new ArrayList<byte[]>();
            try(var guard=maps.observeFrameDraw(aInv,()->true,()->aPose);
                var a=maps.carrier(aInv,()->true,()->aPose,read);
                var b=maps.carrier(bInv,()->true,()->bPose,read);
                var other=maps.carrier(otherInv,()->true,()->pose("other",OVER,0,0),read)){
                a.tick(g->{aOut.addAll(g);return true;});b.tick(g->{bOut.addAll(g);return true;});other.tick(g->{otherOut.addAll(g);return true;});
                for(var packets:List.of(aOut,bOut)){
                    eq(packets.size(),1);var p=PlayMapPackets.decode(packets.removeFirst());
                    eq(p.patch(),Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK)));eq(frameRot(p),List.of(8));
                }
                var ids=new AtomicInteger(100);
                var owner=new LiveItemEntities(new Space(),entities,ids::incrementAndGet,()->{throw new AssertionError();});
                maps.bindPhysicalFrames(owner,END);owner.activate(COLUMN);eq(ids.get(),102);
                var listed=Map.of(COLUMN,1L);
                owner.tick(List.of(),listed,0,2);eq(otherOut.size(),0);
                eq(maps.snapshot(7).contents().frames(),new ListTag(10,List.of(row(A,101,90),row(B,102,270))));
                for(var packets:List.of(aOut,bOut)){
                    for(var wire:packets){var p=PlayMapPackets.decode(wire);eq(p.patch().isEmpty(),true);
                        if(p.decorations().isPresent()){
                            var rotations=frameRot(p);eq(rotations.equals(List.of(4))||rotations.equals(List.of(4,12)),true);
                        }}
                    packets.clear();
                }
                for(int step=2;step<=13;step++){
                    owner.tick(List.of(COLUMN),listed,step,2);
                    a.tick(g->{aOut.addAll(g);return true;});b.tick(g->{bOut.addAll(g);return true;});
                    noPixels(aOut,List.of(4,12));noPixels(bOut,List.of(4,12));eq(otherOut.size(),0);
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),BLANK),true);
                }
                // Place B's real per-holder decoration cadence on
                // its next publication without advancing A's draw step.
                boolean shown=false;
                for(int i=0;i<6&&!shown;i++){b.tick(g->{bOut.addAll(g);return true;});shown=clearDecorations(bOut,List.of(4,12));}
                eq(shown,true);
                for(int i=0;i<4;i++){b.tick(g->{bOut.addAll(g);return true;});eq(clearDecorations(bOut,List.of(4,12)),false);}
                a.tick(g->{aOut.addAll(g);return true;});
                eq(aOut.size(),1);var first=PlayMapPackets.decode(aOut.removeFirst());eq(first.patch(),Optional.of(delta()));
                eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),colors),true);
                // The actual frame owner reloads into new runtime IDs
                // before B's next ordinary turn. B's pending raster
                // packet now carries A's new marker, while B's old
                // marker is still first; the next frame turn restores
                // the final A/B insertion order.
                owner.unload(COLUMN);owner.activate(COLUMN);eq(ids.get(),104);
                owner.tick(List.of(),Map.of(COLUMN,2L),14,2);
                eq(bOut.size(),1);var combined=PlayMapPackets.decode(bOut.removeFirst());
                eq(combined.patch(),Optional.of(delta()));eq(frameRot(combined),List.of(12,4));
                // A already received that raster area. Frame turn cannot
                // resend a color patch to it, only marker changes.
                for(var wire:aOut)eq(PlayMapPackets.decode(wire).patch().isEmpty(),true);aOut.clear();
                eq(otherOut.size(),0);
                var finalRows=new ListTag(10,List.of(row(A,103,90),row(B,104,270)));
                eq(maps.snapshot(7).contents().frames(),finalRows);
                eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),colors),true);
                boolean finalShown=false;
                for(int i=0;i<6&&!finalShown;i++){b.tick(g->{bOut.addAll(g);return true;});finalShown=clearDecorations(bOut,List.of(4,12));}
                eq(finalShown,true);
                // A different real physical row of this same map has
                // no admissible fixed view. Its unresolved observation
                // permanently fences mixed raster/physical publication.
                var uncertain=new LiveItemEntities(new Space(),entities,ids::incrementAndGet,()->{throw new AssertionError();});
                maps.bindPhysicalFrames(uncertain,END);uncertain.activate(UNKNOWN);eq(ids.get(),104);
                a.tick(g->{aOut.addAll(g);return true;});b.tick(g->{bOut.addAll(g);return true;});
                eq(aOut.size(),0);eq(bOut.size(),0);eq(otherOut.size(),0);
                owner.tick(List.of(COLUMN),Map.of(COLUMN,2L),24,2);eq(aOut.size(),0);eq(bOut.size(),0);eq(otherOut.size(),0);
                eq(maps.snapshot(7).contents().frames(),finalRows);
                eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),colors),true);
                owner.unload(COLUMN);uncertain.unload(UNKNOWN);
            }
            eq(Set.copyOf(level.fullDemand()),demand);eq(Arrays.equals(before,Files.readAllBytes(path)),true);
            saved.rescueTick(24);saved.checkpointStockMapFrames();after=Files.readAllBytes(path);
            eq(Arrays.equals(after,before),false);eq(entities.read(COLUMN).digest(),section.digest());eq(entities.read(UNKNOWN).digest(),unknownSection.digest());
        }
        Files.write(path,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(path)),true);
            var map=saved.stockMapScaling().snapshot(7);
            eq(map.contents().frames(),new ListTag(10,List.of(row(A,103,90),row(B,104,270))));
            eq(Arrays.equals(map.contents().colors().value(),colors),true);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-physical-frame-map-raster");
        try{physical(root.resolve("end"));System.out.println("physical frame/raster: matched actual selected carrier+guard, two physical frames replace/grow/reload, pending 2x2 raster with temporary native marker order, unmanaged row fences all, exact CAS/cold rescue");}
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
