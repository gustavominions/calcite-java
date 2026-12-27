package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.game.BlockPos;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockMapBannerUseOwnerTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end",NETHER="minecraft:the_nether";
    private static final int MAP=StockItemData.id("minecraft:filled_map");
    private static final byte[] BLANK=new byte[16384];
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos KEEP=new BlockPos(17,39,16),CHANGE=new BlockPos(18,39,16),RED=new BlockPos(19,39,16);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag row(BlockPos at,String dye,String name){
        var fields=new HashMap<String,Tag>();fields.put("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
        if(dye!=null)fields.put("color",new StringTag(dye));if(name!=null)fields.put("name",new StringTag(name));
        return new CompoundTag(fields);
    }
    private static StockMapScaling.MapData data(String dim,int cx,boolean locked,Tag banners){
        return data(dim,cx,true,locked,banners);
    }
    private static StockMapScaling.MapData data(String dim,int cx,boolean tracking,boolean locked,Tag banners){
        return new StockMapScaling.MapData(dim,cx,16,0,tracking,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),banners,null,null));
    }
    private static Path file(Path root,int id){return root.resolve("data/minecraft/maps/"+id+".dat");}
    static void seedMap(Path root,int id,StockMapScaling.MapData map)throws IOException{
        Files.createDirectories(file(root,id).getParent());
        Files.write(file(root,id),AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",map.packedData()))))));
    }
    private static Stack map(int id){return new Stack(MAP,1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    static StockPlayInventoryOwner inv(SavedWorldStart saved,StockMapScaling maps,Path root,int serial)throws Exception{
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,map(7));
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(9741,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    static AuthoritativeMovement.Snapshot motion(BlockPos at,Mode mode,boolean loaded){
        var p=new Vec3(at.x()+.5,at.y(),at.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                p,p,zero,0,0,0,false,0,loaded,false);
    }
    static void use(LiveBlockUseIngress input,BlockPos p,int sequence,int hand,boolean sent)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.5f,.5f,false,false,sequence)),ignored->{},ignored->sent);
        var ack=new ArrayList<byte[]>();input.beginTick(ack::add);
        if(!ack.isEmpty())eq(Arrays.equals(ack.getFirst(),PlayDiggingBinding.ack(sequence)),true);
    }
    private static PlayMapPackets.Decoration marker(int type,int x,String name,boolean live,int spin){
        return new PlayMapPackets.Decoration(type,(byte)x,(byte)(live?1:0),(byte)(live?spin:8),Optional.of(new StringTag(name)));
    }
    private static List<PlayMapPackets.Decoration> banners(byte[] payload)throws IOException{return banners(payload,7);}
    private static List<PlayMapPackets.Decoration> banners(byte[] payload,int id)throws IOException{
        var map=PlayMapPackets.decode(payload);eq(map.mapId(),id);eq(map.locked(),true);
        return map.decorations().orElseThrow().stream().filter(m->m.type()>=10).toList();
    }
    private static void await(StockLockedMapDelivery.Carrier a,StockLockedMapDelivery.Carrier b,List<PlayMapPackets.Decoration> expected)throws Exception{
        await(a,b,7,expected);
    }
    private static void await(StockLockedMapDelivery.Carrier a,StockLockedMapDelivery.Carrier b,int id,List<PlayMapPackets.Decoration> expected)throws Exception{
        var aa=new ArrayList<byte[]>();var bb=new ArrayList<byte[]>();
        for(int n=0;n<6;n++){
            a.tick(group->{aa.addAll(group);return true;});b.tick(group->{bb.addAll(group);return true;});
        }
        eq(aa.size(),1);eq(bb.size(),1);
        for(var payload:List.of(aa.getFirst(),bb.getFirst())){
            eq(banners(payload,id),expected);eq(PlayMapPackets.decode(payload).patch(),Optional.empty());
        }
    }
    private static ListTag packed(CompoundTag... rows){
        var index=new HashMap<String,Tag>();for(var row:rows){
            int[] p=((IntArrayTag)row.children().get("pos")).value();index.put("banner-"+p[0]+","+p[1]+","+p[2],row);
        }
        return new ListTag(10,List.copyOf(index.values()));
    }
    private static ListTag growthRows(){
        var rows=new ArrayList<Tag>();
        for(int n=0;n<11;n++)rows.add(row(new BlockPos(n*3,39,2+n),null,"row "+n));
        return new ListTag(10,List.copyOf(rows));
    }
    private static ListTag collisionRows(){return StockBannerTreeIndexTest.collisionRows();}
    private static final BlockPos TREE_ALT=StockBannerTreeIndexTest.linkedPhysical();
    private static PlayMapPackets.Decoration liveMarker(BlockPos at,int type,String name,int spin){
        byte x=(byte)(int)((at.x()+.5-16)*2+.5),z=(byte)(int)((at.z()+.5-16)*2+.5);
        return new PlayMapPackets.Decoration(type,x,z,(byte)spin,Optional.of(new StringTag(name)));
    }
    private static ListTag earlySplitRows(){
        String key="banner-"+KEEP.x()+","+KEEP.y()+","+KEEP.z();int h=key.hashCode();int low=(h^(h>>>16))&15;
        var rows=new ArrayList<Tag>();var seen=new HashSet<BlockPos>();
        for(int n=0;n<9;n++){
            int target=low+((n&1)*16);boolean found=false;
            outer:for(int x=0;x<32;x++)for(int z=0;z<32;z++){
                var at=new BlockPos(x,KEEP.y(),z);if(seen.contains(at))continue;
                String candidate="banner-"+x+","+KEEP.y()+","+z;int k=candidate.hashCode();
                if(((k^(k>>>16))&31)==target){
                    seen.add(at);rows.add(row(at,null,"split "+n));found=true;break outer;
                }
            }
            eq(found,true);
        }
        return new ListTag(10,List.copyOf(rows));
    }
    private static List<PlayMapPackets.Decoration> savedIcons(ListTag rows){
        var markers=new ArrayList<PlayMapPackets.Decoration>();
        for(var raw:rows.elements()){
            var m=((CompoundTag)raw).children();int[] at=((IntArrayTag)m.get("pos")).value();
            int dye=m.get("color") instanceof StringTag d?DyeColor.fromSaved(d.value()).ordinal():0;
            // Native clamp_coordinate multiplies by 2 then adds 0.5
            // and truncates toward zero, including negative anchors.
            byte x=(byte)(int)((at[0]-16)*2+.5),z=(byte)(int)((at[2]-16)*2+.5);
            markers.add(new PlayMapPackets.Decoration(dye+10,x,z,(byte)8,Optional.of(m.get("name"))));
        }
        return List.copyOf(markers);
    }
    private static ListTag plus(ListTag rows,CompoundTag extra){return plusAtCapacity(rows,extra,0);}
    private static ListTag plusAtCapacity(ListTag rows,CompoundTag extra,int cap){
        var index=cap==0?new HashMap<String,Tag>():new HashMap<String,Tag>(cap);
        var raw=new ArrayList<Tag>(rows.elements());raw.add(extra);
        for(var row:raw){int[] p=((IntArrayTag)((CompoundTag)row).children().get("pos")).value();
            index.put("banner-"+p[0]+","+p[1]+","+p[2],row);}
        return new ListTag(10,List.copyOf(index.values()));
    }
    private static ListTag atCapacity(ListTag rows,int cap){
        var index=new HashMap<String,Tag>(cap);
        for(var row:rows.elements()){int[] p=((IntArrayTag)((CompoundTag)row).children().get("pos")).value();
            index.put("banner-"+p[0]+","+p[1]+","+p[2],row);}
        return new ListTag(10,List.copyOf(index.values()));
    }
    private static ListTag wideRows(int count){
        var table=StockBannerIndex.read(null);var raw=new ArrayList<Tag>();
        outer:for(int y=0;y<256;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var r=row(new BlockPos(x,y,z),null,"wide "+raw.size());
            var next=table.put(r);if(next==null||!next.listOnly())continue;table=next;raw.add(r);
            if(raw.size()==count)break outer;
        }
        eq(raw.size(),count);eq(StockBannerIndex.read(new ListTag(10,raw)),table);return new ListTag(10,raw);
    }
    private static void physical(Path root,String dimension,boolean tracking,long gameTime)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        if(dimension.equals(NETHER))StockCeilingMapRasterOwnerTest.seedNether(root);else StockEndMapRasterOwnerTest.seedEnd(root);
        // Native LevelData.time (not day or relative tick) is the
        // exact source of live Nether banner rotation.
        var levelDat=root.resolve("level.dat");
        Named meta;try(var in=Files.newInputStream(levelDat)){meta=NbtCodec.readCompressedNamed(in,NbtCodec.DEFAULT_LIMITS);}
        var rootFields=new HashMap<>(((CompoundTag)meta.tag()).children());
        var dataFields=new HashMap<>(((CompoundTag)rootFields.get("Data")).children());
        dataFields.put("Time",new LongTag(gameTime));rootFields.put("Data",new CompoundTag(dataFields));
        Files.write(levelDat,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(meta.name(),new CompoundTag(rootFields)))));
        StockRasterBannerCheckOwnerTest.seedBannerChunk(root,dimension,false,tracking&&dimension.equals(END)?TREE_ALT:null);
        int phase=(int)(gameTime/10L),spin=dimension.equals(NETHER)?((phase*phase*34187121+phase*121)>>15)&15:8;
        var old=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{CHANGE.x(),CHANGE.y(),CHANGE.z()}),
                "color",new StringTag("blue"),"name",new CompoundTag(Map.of("text",new StringTag("old")))));
        var rawKeep=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{KEEP.x(),KEEP.y(),KEEP.z()}),
                "color",new StringTag("blue"),"name",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "type",new StringTag("text"),"text",new StringTag("keep")))))));
        var rawRows=new ListTag(10,List.of(old,rawKeep));
        seedMap(root,7,data(dimension,16,tracking,true,rawRows));
        seedMap(root,8,data(OVER,16,true,null));seedMap(root,9,data(dimension,-1000,tracking,true,null));seedMap(root,10,data(dimension,16,tracking,false,null));
        byte[] original=Files.readAllBytes(file(root,7)),after;
        boolean grow=tracking&&dimension.equals(END);
        var baseGrowth=growthRows();var collision=collisionRows();var wide=wideRows(255);
        byte[] beforeGrowth=null,afterGrowth=null,beforeCollision=null,afterCollision=null,beforeWide=null,afterWide=null,beforeTracked=null,afterTracked=null;
        if(grow){
            seedMap(root,11,data(dimension,16,true,true,baseGrowth));
            seedMap(root,12,data(dimension,16,true,true,collision));
            seedMap(root,13,data(dimension,16,false,true,wide));
            beforeGrowth=Files.readAllBytes(file(root,11));beforeCollision=Files.readAllBytes(file(root,12));
            beforeWide=Files.readAllBytes(file(root,13));
        }
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-map-banner-use-rescue"));
        var kept=row(KEEP,"blue","keep");var changed=row(CHANGE,"blue","new");var red=row(RED,"red","same name");
        var alt=row(TREE_ALT,"blue","tree alt");
        var treeFinal=StockBannerIndex.read(collision);
        for(int i=0;i<2;i++)treeFinal=treeFinal.put(kept).remove(Set.of(StockBannerIndex.key(kept)));
        treeFinal=treeFinal.put(kept).put(alt).remove(Set.of(StockBannerIndex.key(kept))).put(kept);
        eq(treeFinal.listOnly(),false);
        ListTag last=packed(changed,kept,red);
        var wideFinal=plusAtCapacity(plusAtCapacity(wide,changed,512),red,512);
        var trackedRows=plusAtCapacity(wide,kept,512);
        if(grow){
            seedMap(root,14,data(dimension,16,true,true,trackedRows));
            beforeTracked=Files.readAllBytes(file(root,14));
        }

        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var levels=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,dimension)))){
            eq(levels.authoritativeGameTime(),OptionalLong.of(gameTime));
            var level=levels.level(dimension);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();var actor=inv(saved,maps,root,1);
            var recipient=inv(saved,maps,root,2);var stats=new PlayerStatistics(true);actor.bindStatistics(stats);
            var world=new LivePlayWorld(level,false,e->{throw new AssertionError("banner toggle mutated terrain");});
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,key->REG.blockStates().decode(new StringTag(key)),fluids,512);
            var motion=new AtomicReference<>(motion(KEEP,Mode.SURVIVAL,true));var protect=new AtomicBoolean();
            var swings=new AtomicInteger();
            var input=new LiveBlockUseIngress(world,blocks,actor,motion::get,()->false,0,256,
                    p->true,p->protect.get(),box->true,h->swings.incrementAndGet(),null,false,MovementShapeCatalog.builtin(),new UUID(9741,1));
            input.withPlayerEntity(1);
            // Real existing authoritative world clock, with a missing
            // receipt control for the Nether mutation.
            var timeAvailable=new AtomicBoolean(true);
            input.withMapBannerUse(maps,dimension,()->timeAvailable.get()?levels.authoritativeGameTime():OptionalLong.empty());
            var poseA=new StockLockedMapDelivery.Pose("a",dimension,17,16,0,false,levels.authoritativeGameTime());
            var poseB=new StockLockedMapDelivery.Pose("b",dimension,20,16,0,false,levels.authoritativeGameTime());
            try(var a=maps.carrier(actor,()->true,()->poseA);var b=maps.carrier(recipient,()->true,()->poseB)){
                var initial=new ArrayList<byte[]>();a.tick(g->{initial.addAll(g);return true;});
                b.tick(g->{initial.addAll(g);return true;});
                eq(initial.size(),2);for(var p:initial)eq(banners(p),List.of(marker(21,4,"old",false,spin),marker(21,2,"keep",false,spin)));
                int seq=1;
                if(dimension.equals(NETHER)){timeAvailable.set(false);use(input,KEEP,seq++,0,true);timeAvailable.set(true);}
                protect.set(true);use(input,KEEP,seq++,0,true);protect.set(false);
                use(input,KEEP,seq++,0,false);use(input,KEEP,seq++,1,true);
                motion.set(motion(new BlockPos(100,39,100),Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                motion.set(motion(KEEP,Mode.SPECTATOR,true));use(input,KEEP,seq++,0,true);
                motion.set(motion(KEEP,Mode.ADVENTURE,true));use(input,KEEP,seq++,0,true);
                motion.set(motion(KEEP,Mode.SURVIVAL,false));use(input,KEEP,seq++,0,true);
                motion.set(motion(KEEP,Mode.SURVIVAL,true));
                for(int id:List.of(8,9,10,999)){actor.inventory().setMenuSlot(36,map(id));use(input,KEEP,seq++,0,true);}
                actor.inventory().setMenuSlot(36,new Stack(MAP,1,List.of()));use(input,KEEP,seq++,0,true);
                actor.inventory().setMenuSlot(36,map(7));use(input,new BlockPos(17,40,16),seq++,0,true);
                eq(maps.snapshot(7).contents().banners(),rawRows);eq(stats.value("minecraft:used","minecraft:filled_map"),0);
                eq(swings.get(),0);
                // The existing map's raw singleton typed literal and the actual
                // active banner's canonical StringTag are semantically equal.
                // Remove, rather than replacing the marker with a new shape.
                use(input,KEEP,seq++,0,true);eq(maps.snapshot(7).contents().banners(),packed(old));
                await(a,b,List.of(marker(21,4,"old",false,spin)));
                use(input,KEEP,seq++,0,true);eq(maps.snapshot(7).contents().banners(),packed(old,kept));
                await(a,b,List.of(marker(21,4,"old",false,spin),marker(21,3,"keep",true,spin)));
                use(input,KEEP,seq++,0,true);eq(maps.snapshot(7).contents().banners(),packed(old));
                await(a,b,List.of(marker(21,4,"old",false,spin)));
                use(input,KEEP,seq++,0,true);
                await(a,b,List.of(marker(21,4,"old",false,spin),marker(21,3,"keep",true,spin)));
                motion.set(motion(CHANGE,Mode.SURVIVAL,true));use(input,CHANGE,seq++,0,true);
                await(a,b,List.of(marker(21,5,"new",true,spin),marker(21,3,"keep",true,spin)));
                motion.set(motion(RED,Mode.SURVIVAL,true));use(input,RED,seq++,0,true);
                await(a,b,List.of(marker(21,5,"new",true,spin),marker(21,3,"keep",true,spin),marker(24,7,"same name",true,spin)));
                eq(maps.snapshot(7).contents().banners(),last);eq(actor.held(),map(7));
                eq(stats.value("minecraft:used","minecraft:filled_map"),6);
                if(grow){
                    actor.inventory().setMenuSlot(36,map(11));recipient.inventory().setMenuSlot(36,map(11));
                    var first=new ArrayList<byte[]>();a.tick(g->{first.addAll(g);return true;});
                    b.tick(g->{first.addAll(g);return true;});eq(first.size(),2);
                    for(var p:first)eq(banners(p,11),savedIcons(baseGrowth));
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                    var icons=new ArrayList<>(savedIcons(baseGrowth));icons.add(marker(21,3,"keep",true,spin));
                    await(a,b,11,icons);eq(maps.snapshot(11).contents().banners(),plus(baseGrowth,kept));
                    motion.set(motion(CHANGE,Mode.SURVIVAL,true));use(input,CHANGE,seq++,0,true);
                    icons.add(marker(21,5,"new",true,spin));await(a,b,11,icons);
                    eq(maps.snapshot(11).contents().bannerIndex().capacity(),32);
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                    icons.remove(marker(21,3,"keep",true,spin));await(a,b,11,icons);
                    motion.set(motion(CHANGE,Mode.SURVIVAL,true));use(input,CHANGE,seq++,0,true);
                    await(a,b,11,savedIcons(baseGrowth));
                    eq(maps.snapshot(11).contents().banners(),atCapacity(baseGrowth,32));
                    eq(maps.snapshot(11).contents().bannerIndex().capacity(),32);
                    motion.set(motion(RED,Mode.SURVIVAL,true));use(input,RED,seq++,0,true);
                    icons=new ArrayList<>(savedIcons(baseGrowth));icons.add(marker(24,7,"same name",true,spin));
                    await(a,b,11,icons);eq(maps.snapshot(11).contents().banners(),plusAtCapacity(baseGrowth,red,32));
                    eq(maps.snapshot(11).contents().bannerIndex().capacity(),32);
                    // Eight same-bin saved rows at all three
                    // capacities. The same actual clicked ninth key
                    // causes early growth to 32 then 64 (retained
                    // after removal), then an actual native tree at 64.
                    // No reconstructed default table.
                    actor.inventory().setMenuSlot(36,map(12));recipient.inventory().setMenuSlot(36,map(12));
                    var cPackets=new ArrayList<byte[]>();a.tick(g->{cPackets.addAll(g);return true;});
                    b.tick(g->{cPackets.addAll(g);return true;});eq(cPackets.size(),2);
                    for(var p:cPackets)eq(banners(p,12),savedIcons(collision));
                    eq(maps.snapshot(12).contents().bannerIndex().capacity(),16);
                    var cIcons=new ArrayList<>(savedIcons(collision));cIcons.add(marker(21,3,"keep",true,spin));
                    var cRows=new ArrayList<>(collision.elements());cRows.add(kept);
                    var nine=new ListTag(10,cRows);var receipt=StockBannerIndex.read(collision);
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));
                    for(int cap:List.of(32,64)){
                        use(input,KEEP,seq++,0,true);
                        receipt=receipt.put(kept);eq(maps.snapshot(12).contents().bannerIndex(),receipt);
                        eq(maps.snapshot(12).contents().bannerIndex().capacity(),cap);
                        eq(maps.snapshot(12).contents().banners(),nine);await(a,b,12,cIcons);
                        use(input,KEEP,seq++,0,true);
                        receipt=receipt.remove(Set.of(StockBannerIndex.key(kept)));eq(maps.snapshot(12).contents().bannerIndex(),receipt);
                        eq(maps.snapshot(12).contents().bannerIndex().capacity(),cap);
                        eq(maps.snapshot(12).contents().banners(),collision);await(a,b,12,savedIcons(collision));
                    }
                    use(input,KEEP,seq++,0,true);
                    receipt=receipt.put(kept);eq(receipt.listOnly(),false);
                    eq(maps.snapshot(12).contents().bannerIndex(),receipt);
                    eq(maps.snapshot(12).contents().banners(),receipt.pack());await(a,b,12,cIcons);
                    // Actual source adds a distinct same-bin banner
                    // into the live RB tree, then removes/reinserts
                    // the original key with its exact retained links.
                    motion.set(motion(TREE_ALT,Mode.SURVIVAL,true));use(input,TREE_ALT,seq++,0,true);
                    receipt=receipt.put(alt);eq(maps.snapshot(12).contents().bannerIndex(),receipt);
                    var altIcon=liveMarker(TREE_ALT,21,"tree alt",spin);cIcons.add(altIcon);await(a,b,12,cIcons);
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                    receipt=receipt.remove(Set.of(StockBannerIndex.key(kept)));eq(maps.snapshot(12).contents().bannerIndex(),receipt);
                    cIcons.remove(marker(21,3,"keep",true,spin));await(a,b,12,cIcons);
                    use(input,KEEP,seq++,0,true);receipt=receipt.put(kept);eq(receipt,treeFinal);
                    eq(maps.snapshot(12).contents().bannerIndex(),treeFinal);
                    cIcons.add(marker(21,3,"keep",true,spin));await(a,b,12,cIcons);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),19);
                    // Near native bound: existing real 255-row
                    // nontracking map shares the same actual recipients.
                    actor.inventory().setMenuSlot(36,map(13));recipient.inventory().setMenuSlot(36,map(13));
                    var high=new ArrayList<byte[]>();a.tick(g->{high.addAll(g);return true;});
                    b.tick(g->{high.addAll(g);return true;});eq(high.size(),2);
                    for(var p:high)eq(banners(p,13),savedIcons(wide));
                    eq(maps.snapshot(13).contents().bannerIndex().capacity(),512);
                    use(input,KEEP,seq++,0,true);
                    var highIcons=new ArrayList<>(savedIcons(wide));highIcons.add(marker(21,3,"keep",true,spin));
                    await(a,b,13,highIcons);eq(maps.snapshot(13).contents().banners(),plusAtCapacity(wide,kept,512));
                    motion.set(motion(CHANGE,Mode.SURVIVAL,true));
                    // A current registered holder with an alternate
                    // map item cannot borrow the new larger source.
                    recipient.inventory().setMenuSlot(36,new Stack(StockItemData.id("minecraft:ocean_monument_map"),1,
                            List.of(new Change(Component.MAP_ID,new NumberValue(13)))));
                    use(input,CHANGE,seq++,0,true);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),20);
                    eq(maps.snapshot(13).contents().bannerIndex().rows().size(),256);
                    recipient.inventory().setMenuSlot(36,map(13));
                    use(input,CHANGE,seq++,0,true);
                    highIcons.add(marker(21,5,"new",true,spin));await(a,b,13,highIcons);
                    eq(maps.snapshot(13).contents().bannerIndex().rows().size(),257);
                    eq(maps.snapshot(13).literalBoundarySource(),true);
                    eq(maps.snapshot(13).contents().banners(),plusAtCapacity(plusAtCapacity(wide,kept,512),changed,512));
                    // The actual existing 257 tracked banner markers
                    // refuse another distinct key (258).
                    motion.set(motion(RED,Mode.SURVIVAL,true));use(input,RED,seq++,0,true);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),21);
                    eq(maps.snapshot(13).contents().bannerIndex().rows().size(),257);
                    // Same semantic physical banner removal bypasses
                    // native tracked_over even while tracked==257.
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                    highIcons.remove(marker(21,3,"keep",true,spin));await(a,b,13,highIcons);
                    eq(maps.snapshot(13).contents().banners(),plusAtCapacity(wide,changed,512));
                    motion.set(motion(RED,Mode.SURVIVAL,true));use(input,RED,seq++,0,true);
                    highIcons.add(marker(24,7,"same name",true,spin));await(a,b,13,highIcons);
                    eq(maps.snapshot(13).contents().banners(),wideFinal);
                    eq(maps.snapshot(13).contents().bannerIndex().capacity(),512);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),23);
                    // A tracking map's actual live count includes its
                    // two current player icons, not only saved banners.
                    // 256 saved rows + 2 players refuses a new key;
                    // same-banner removal still succeeds at >256.
                    actor.inventory().setMenuSlot(36,map(14));recipient.inventory().setMenuSlot(36,map(14));
                    var trackingPackets=new ArrayList<byte[]>();a.tick(g->{trackingPackets.addAll(g);return true;});
                    b.tick(g->{trackingPackets.addAll(g);return true;});eq(trackingPackets.size(),2);
                    for(var p:trackingPackets)eq(banners(p,14),savedIcons(trackedRows));
                    var marked=PlayMapPackets.decode(trackingPackets.getLast()).decorations().orElseThrow();
                    eq(marked.stream().filter(m->m.type()==0).count(),2L);
                    motion.set(motion(CHANGE,Mode.SURVIVAL,true));use(input,CHANGE,seq++,0,true);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),23);eq(maps.snapshot(14).contents().banners(),trackedRows);
                    motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                    await(a,b,14,savedIcons(atCapacity(wide,512)));
                    eq(maps.snapshot(14).contents().bannerIndex().rows().size(),255);
                    use(input,KEEP,seq++,0,true); // 255 banners + 2 live player marks still exceeds 256.
                    eq(stats.value("minecraft:used","minecraft:filled_map"),24);
                    eq(maps.snapshot(14).contents().banners(),atCapacity(wide,512));
                    eq(Arrays.equals(beforeGrowth,Files.readAllBytes(file(root,11))),true);
                    eq(Arrays.equals(beforeCollision,Files.readAllBytes(file(root,12))),true);
                    eq(Arrays.equals(beforeWide,Files.readAllBytes(file(root,13))),true);
                    eq(Arrays.equals(beforeTracked,Files.readAllBytes(file(root,14))),true);
                }
                eq(Arrays.equals(original,Files.readAllBytes(file(root,7))),true);
            }
            eq(Set.copyOf(level.fullDemand()),demand);saved.rescueTick(40);saved.checkpointStockMapFrames();after=Files.readAllBytes(file(root,7));
            eq(Arrays.equals(original,after),false);
            if(grow){afterGrowth=Files.readAllBytes(file(root,11));eq(Arrays.equals(beforeGrowth,afterGrowth),false);
                afterWide=Files.readAllBytes(file(root,13));eq(Arrays.equals(beforeWide,afterWide),false);
                afterTracked=Files.readAllBytes(file(root,14));eq(Arrays.equals(beforeTracked,afterTracked),false);
                afterCollision=Files.readAllBytes(file(root,12));eq(Arrays.equals(beforeCollision,afterCollision),false);}
        }
        Files.write(file(root,7),original);if(grow){Files.write(file(root,11),beforeGrowth);Files.write(file(root,12),beforeCollision);Files.write(file(root,13),beforeWide);Files.write(file(root,14),beforeTracked);}
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file(root,7))),true);
            var maps=saved.stockMapScaling();eq(maps.snapshot(7).contents().banners(),last);
            var p=new StockLockedMapDelivery.Pose("cold",dimension,17,16,0,false,OptionalLong.of(gameTime));
            try(var c=maps.carrier(inv(saved,maps,root,3),()->true,()->p)){
                var out=new ArrayList<byte[]>();c.tick(g->{out.addAll(g);return true;});eq(out.size(),1);
                var expected=last.elements().stream().map(raw->{
                    var fields=((CompoundTag)raw).children();int[] at=((IntArrayTag)fields.get("pos")).value();
                    var dye=((StringTag)fields.get("color")).value();String name=((StringTag)fields.get("name")).value();
                    return marker(dye.equals("red")?24:21,(at[0]-16)*2,name,false,spin);
                }).toList();
                eq(banners(out.getFirst()),expected);
            }
            if(grow){
                eq(Arrays.equals(afterGrowth,Files.readAllBytes(file(root,11))),true);
                eq(Arrays.equals(afterCollision,Files.readAllBytes(file(root,12))),true);
                eq(maps.snapshot(12).contents().bannerIndex(),StockBannerIndex.read(treeFinal.pack()));
                eq(maps.snapshot(12).contents().bannerIndex().listOnly(),true);
                eq(maps.snapshot(12).contents().banners(),treeFinal.pack());
                eq(maps.snapshot(11).contents().banners(),plusAtCapacity(baseGrowth,red,32));
                eq(maps.snapshot(11).contents().bannerIndex().capacity(),16);
                eq(Arrays.equals(afterWide,Files.readAllBytes(file(root,13))),true);
                eq(maps.snapshot(13).contents().banners(),wideFinal);
                eq(maps.snapshot(13).literalBoundarySource(),true);
                eq(Arrays.equals(afterTracked,Files.readAllBytes(file(root,14))),true);
                eq(maps.snapshot(14).contents().banners(),atCapacity(wide,512));
                var cold=inv(saved,maps,root,4);cold.inventory().setMenuSlot(36,map(11));
                try(var c=maps.carrier(cold,()->true,()->p)){
                    var out=new ArrayList<byte[]>();c.tick(g->{out.addAll(g);return true;});eq(out.size(),1);
                    eq(banners(out.getFirst(),11),savedIcons(plusAtCapacity(baseGrowth,red,32)));
                }
                cold.inventory().setMenuSlot(36,map(12));
                try(var c=maps.carrier(cold,()->true,()->p)){
                    var out=new ArrayList<byte[]>();c.tick(g->{out.addAll(g);return true;});eq(out.size(),1);
                    eq(banners(out.getFirst(),12),savedIcons((ListTag)treeFinal.pack()));
                }
                cold.inventory().setMenuSlot(36,map(13));
                try(var c=maps.carrier(cold,()->true,()->p)){
                    var out=new ArrayList<byte[]>();c.tick(g->{out.addAll(g);return true;});eq(out.size(),1);
                    eq(banners(out.getFirst(),13),savedIcons(wideFinal));
                }
            }
        }
    }
    private static void removeColdBoundary(Path root)throws Exception{
        var journal=root.resolveSibling(root.getFileName()+"-map-banner-use-rescue");
        byte[] before=Files.readAllBytes(file(root,13)),after;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var levels=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=levels.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            var source=maps.snapshot(13);eq(source.literalBoundarySource(),true);
            var raw=(ListTag)source.contents().banners();eq(raw.elements().size(),257);
            var actor=inv(saved,maps,root,30);actor.inventory().setMenuSlot(36,map(13));
            var recipient=inv(saved,maps,root,31);recipient.inventory().setMenuSlot(36,map(13));
            var stats=new PlayerStatistics(true);actor.bindStatistics(stats);
            var world=new LivePlayWorld(level,false,e->{throw new AssertionError("boundary removal edited terrain");});
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,key->REG.blockStates().decode(new StringTag(key)),fluids,512);
            var input=new LiveBlockUseIngress(world,blocks,actor,()->motion(CHANGE,Mode.SURVIVAL,true),()->false,
                    0,256,p->true,p->false,box->true,h->{},null,false,MovementShapeCatalog.builtin(),new UUID(9741,30));
            input.withPlayerEntity(30);input.withMapBannerUse(maps,END,levels::authoritativeGameTime);
            // Even an otherwise admitted locked item interaction
            // cannot create a new holder for this boundary mutation.
            use(input,CHANGE,1,0,true);eq(maps.snapshot(13),source);
            eq(stats.value("minecraft:used","minecraft:filled_map"),0);
            var poseA=new StockLockedMapDelivery.Pose("a-cold",END,17,16,0,false,levels.authoritativeGameTime());
            var poseB=new StockLockedMapDelivery.Pose("b-cold",END,20,16,0,false,levels.authoritativeGameTime());
            try(var a=maps.carrier(actor,()->true,()->poseA);var b=maps.carrier(recipient,()->true,()->poseB)){
                var packets=new ArrayList<byte[]>();a.tick(g->{packets.addAll(g);return true;});
                b.tick(g->{packets.addAll(g);return true;});eq(packets.size(),2);
                for(var p:packets)eq(banners(p,13),savedIcons(raw));
                use(input,CHANGE,2,0,true);
                var expectedIcons=new ArrayList<>(savedIcons(raw));eq(expectedIcons.remove(marker(21,4,"new",false,8)),true);
                await(a,b,13,expectedIcons);
                eq(stats.value("minecraft:used","minecraft:filled_map"),1);
                var kept=raw.elements().stream().filter(t->!at(t).equals(CHANGE)).toList();
                eq(maps.snapshot(13).contents().banners(),atCapacity(new ListTag(10,kept),512));
                eq(maps.snapshot(13).contents().bannerIndex().rows().size(),256);
                eq(maps.snapshot(13).literalBoundarySource(),false);
                eq(Arrays.equals(before,Files.readAllBytes(file(root,13))),true);
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            saved.rescueTick(60);saved.checkpointStockMapFrames();after=Files.readAllBytes(file(root,13));
            eq(Arrays.equals(before,after),false);
        }
        Files.write(file(root,13),before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file(root,13))),true);
            var map=saved.stockMapScaling().snapshot(13);
            eq(map.contents().bannerIndex().rows().size(),256);eq(map.bannerAt(CHANGE),null);
        }
    }
    /** Actual 256→257 tree-backed tracked boundary under the same
     * selected stock ingress, ordinary existing holders and save CAS. */
    private static void physicalTreeBoundary(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockEndMapRasterOwnerTest.seedEnd(root);
        StockRasterBannerCheckOwnerTest.seedBannerChunk(root,false);
        var raw=StockBannerTreeIndexTest.treeBoundaryRows(false);
        var initial=data(END,16,false,true,raw);seedMap(root,7,initial);
        seedMap(root,8,data(END,16,true,true,raw)); // two real player marks add to tracked count
        var file=file(root,7);byte[] before=Files.readAllBytes(file),after=before;
        byte[] trackedBefore=Files.readAllBytes(file(root,8));
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-tree-boundary-rescue"));
        var keep=row(KEEP,"blue","keep");var key=StockBannerIndex.key(keep);
        var expected=initial.contents().bannerIndex();Tag packed=raw;
        for(int round=0;round<2;round++){
            boolean cold=round==1;
            try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
                var levels=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                        StockEndMapRasterOwnerTest.spec(root,END)))){
                eq(Arrays.equals(after,Files.readAllBytes(file)),true);
                if(cold)expected=StockBannerIndex.read(packed);
                var level=levels.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                        new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
                level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
                var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
                var source=maps.snapshot(7);eq(source.contents().bannerIndex(),expected);
                eq(source.contents().banners(),packed);eq(source.literalBoundarySource(),cold);
                eq(expected.capacity(),512);eq(expected.listOnly(),false);
                var actor=inv(saved,maps,root,20+round*2);var recipient=inv(saved,maps,root,21+round*2);
                var stats=new PlayerStatistics(true);actor.bindStatistics(stats);
                var world=new LivePlayWorld(level,false,e->{throw new AssertionError("tree boundary changed terrain");});
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(1),1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,k->REG.blockStates().decode(new StringTag(k)),fluids,512);
                var motion=new AtomicReference<>(motion(KEEP,Mode.SURVIVAL,true));
                var input=new LiveBlockUseIngress(world,blocks,actor,motion::get,()->false,0,256,
                        p->true,p->false,box->true,h->{},null,false,MovementShapeCatalog.builtin(),new UUID(9741,20+round*2));
                input.withPlayerEntity(20+round*2);input.withMapBannerUse(maps,END,levels::authoritativeGameTime);
                int seq=1;
                // Neither a transition into 257 nor a cold removal
                // may manufacture a new boundary holder.
                use(input,KEEP,seq++,0,true);eq(maps.snapshot(7),source);
                eq(stats.value("minecraft:used","minecraft:filled_map"),0);
                var poseA=new StockLockedMapDelivery.Pose("tree-a",END,17,16,0,false,levels.authoritativeGameTime());
                var poseB=new StockLockedMapDelivery.Pose("tree-b",END,20,16,0,false,levels.authoritativeGameTime());
                try(var a=maps.carrier(actor,()->true,()->poseA);var b=maps.carrier(recipient,()->true,()->poseB)){
                    var first=new ArrayList<byte[]>();a.tick(g->{first.addAll(g);return true;});b.tick(g->{first.addAll(g);return true;});
                    eq(first.size(),2);var icons=new ArrayList<>(savedIcons((ListTag)packed));
                    for(var p:first)eq(banners(p),icons);
                    if(!cold){
                        recipient.inventory().setMenuSlot(36,new Stack(StockItemData.id("minecraft:ocean_monument_map"),1,
                                List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
                        use(input,KEEP,seq++,0,true);eq(maps.snapshot(7),source);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),0);
                        recipient.inventory().setMenuSlot(36,map(7));
                        use(input,KEEP,seq++,0,true);expected=expected.put(keep);
                        icons.add(marker(21,3,"keep",true,8));await(a,b,icons);
                        eq(maps.snapshot(7).contents().bannerIndex(),expected);
                        eq(maps.snapshot(7).literalBoundarySource(),true);eq(expected.rows().size(),257);
                        motion.set(motion(CHANGE,Mode.SURVIVAL,true));use(input,CHANGE,seq++,0,true);
                        eq(maps.snapshot(7).contents().bannerIndex(),expected);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),1); // 258 refused
                        motion.set(motion(KEEP,Mode.SURVIVAL,true));use(input,KEEP,seq++,0,true);
                        expected=expected.remove(Set.of(key));icons.remove(marker(21,3,"keep",true,8));await(a,b,icons);
                        eq(maps.snapshot(7).contents().bannerIndex(),expected);
                        eq(maps.snapshot(7).literalBoundarySource(),false);eq(expected.rows().size(),256);
                        use(input,KEEP,seq++,0,true);expected=expected.put(keep);
                        icons.add(marker(21,3,"keep",true,8));await(a,b,icons);
                        eq(maps.snapshot(7).contents().bannerIndex(),expected);
                        eq(maps.snapshot(7).literalBoundarySource(),true);eq(expected.rows().size(),257);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),3);
                        // Existing two real live player marks count
                        // alongside 256 banners. No 257th new key.
                        actor.inventory().setMenuSlot(36,map(8));recipient.inventory().setMenuSlot(36,map(8));
                        var tracked=new ArrayList<byte[]>();a.tick(g->{tracked.addAll(g);return true;});
                        b.tick(g->{tracked.addAll(g);return true;});eq(tracked.size(),2);
                        eq(PlayMapPackets.decode(tracked.getLast()).decorations().orElseThrow().stream().filter(m->m.type()==0).count(),2L);
                        var trackedSource=maps.snapshot(8);eq(trackedSource.contents().bannerIndex(),initial.contents().bannerIndex());
                        use(input,KEEP,seq++,0,true);eq(maps.snapshot(8),trackedSource);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),3);
                    }else{
                        use(input,KEEP,seq++,0,true);expected=expected.remove(Set.of(key));
                        eq(icons.remove(marker(21,2,"keep",false,8)),true);await(a,b,icons);
                        eq(maps.snapshot(7).contents().bannerIndex(),expected);
                        eq(maps.snapshot(7).literalBoundarySource(),false);eq(expected.rows().size(),256);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),1);
                    }
                    eq(expected.capacity(),512);eq(expected.listOnly(),false);
                    packed=expected.pack();eq(maps.snapshot(7).contents().banners(),packed);
                    eq(Arrays.equals(after,Files.readAllBytes(file)),true);
                }
                eq(Set.copyOf(level.fullDemand()),demand);
                saved.rescueTick(90+round*20);saved.checkpointStockMapFrames();
                before=after;after=Files.readAllBytes(file);eq(Arrays.equals(before,after),false);
                eq(Arrays.equals(trackedBefore,Files.readAllBytes(file(root,8))),true);
            }
            Files.write(file,before); // actual rescue must expose exact after-image
        }
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var finalMap=saved.stockMapScaling().snapshot(7);
            eq(finalMap.contents().banners(),packed);eq(finalMap.contents().bannerIndex(),StockBannerIndex.read(packed));
            eq(finalMap.contents().bannerIndex().capacity(),512);eq(finalMap.contents().bannerIndex().listOnly(),false);
            eq(finalMap.bannerAt(KEEP),null);
        }
    }
    private static void bounded(){
        var literal=new StringTag("exact ☆");
        eq(StockSavedMapDecorations.plainLiteralName(literal),literal);
        eq(StockSavedMapDecorations.plainLiteralName(new CompoundTag(Map.of("text",literal))),literal);
        eq(StockSavedMapDecorations.plainLiteralName(new ListTag(10,List.of(
                new CompoundTag(Map.of("text",literal,"type",new StringTag("text")))))) ,literal);
        eq(StockSavedMapDecorations.plainLiteralName(new CompoundTag(Map.of("text",literal,"bold",new ByteTag((byte)0)))),null);
        eq(StockSavedMapDecorations.plainLiteralName(new ListTag(8,List.of(literal,literal))),null);
        var source=data(END,16,true,null);
        var at=new BlockPos(17,39,16);var one=source.toggleLiteralBanner(at,0,null);
        eq(one.contents().banners(),new ListTag(10,List.of(row(at,null,null))));
        var removed=one.toggleLiteralBanner(at,0,null);
        eq(removed.packedData(),source.packedData()); // native omits empty field
        eq(removed.contents().bannerIndex().capacity(),16);eq(source.contents().bannerIndex().capacity(),0);
        eq(source.toggleLiteralBanner(new BlockPos(78,39,16),0,null)!=null,true);
        eq(source.toggleLiteralBanner(new BlockPos(79,39,16),0,null),null); // x+.5 outside ±63
        eq(source.toggleLiteralBanner(at,16,null),null);
        eq(source.toggleLiteralBanner(at,0,new CompoundTag(Map.of("text",new StringTag("rich")))),null);
        var twelve=source;for(int i=0;i<12;i++)twelve=twelve.toggleLiteralBanner(new BlockPos(17+i,39,16),1,null);
        var thirteen=twelve.toggleLiteralBanner(new BlockPos(29,39,16),1,null);
        eq(thirteen.contents().bannerIndex().capacity(),32);
        var shrunk=thirteen.toggleLiteralBanner(new BlockPos(29,39,16),1,null);
        eq(shrunk.contents().bannerIndex().capacity(),32);
        eq(StockMapScaling.MapData.read(shrunk.packedData()).contents().bannerIndex().capacity(),16);
        eq(twelve.toggleLiteralBanner(at,1,null)!=null,true);
        eq(data(END,16,false,null).toggleLiteralBanner(at,0,null)!=null,true);
        eq(data(END,16,false,false,null).toggleLiteralBanner(at,0,null)!=null,true);
        eq(data(NETHER,16,true,null).toggleLiteralBanner(at,0,null)!=null,true);
    }
    private static void literalBoundary(boolean tree){
        var raw=tree?StockBannerTreeIndexTest.treeBoundaryRows(false):wideRows(256);
        var source=data(END,16,false,true,raw);
        var boundary=source.toggleLiteralBanner(KEEP,11,new StringTag("keep"));
        eq(boundary.literalBoundarySource(),true);
        eq(boundary.contents().bannerIndex().rows().size(),257);
        eq(boundary.contents().bannerIndex().listOnly(),!tree);
        eq(StockSavedMapDecorations.read(boundary.contents()),null);
        eq(StockSavedMapDecorations.readDirect(boundary.contents()),null);
        eq(StockSavedMapDecorations.readCartography(boundary.contents()),null);
        eq(boundary.lockedCopy(true),null);eq(boundary.lockedCopy(false),null);
        eq(boundary.replaceableFrameSource(),false);eq(boundary.managedFrameRasterSource(),false);
        eq(boundary.toggleLiteralBanner(CHANGE,11,new StringTag("new")),null);
        var removed=boundary.toggleLiteralBanner(KEEP,11,new StringTag("keep"));
        eq(removed.contents().bannerIndex().rows().size(),256);eq(removed.literalBoundarySource(),false);
        var r=new ArrayList<>(boundary.contents().bannerIndex().rows());
        var fields=new HashMap<>(r.getLast().children());
        fields.put("name",new CompoundTag(Map.of("text",new StringTag("rich"),"bold",new ByteTag((byte)1))));
        r.set(r.size()-1,new CompoundTag(fields));
        var rich=data(END,16,false,true,new ListTag(10,List.copyOf(r)));
        eq(rich.literalBoundarySource(),false);eq(rich.literalBannerToggleSource(),false);
        var clipped=new ArrayList<>(boundary.contents().bannerIndex().rows());
        clipped.set(clipped.size()-1,row(new BlockPos(1000,39,1000),null,"off map"));
        var clippedMap=data(END,16,false,true,new ListTag(10,List.copyOf(clipped)));
        eq(clippedMap.literalBoundarySource(),false);
        var frame=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{17,39,16}),
                "rotation",new IntTag(90),"entity_id",new IntTag(1)));
        var framed=new StockMapScaling.MapData(END,16,16,0,true,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),boundary.contents().banners(),new ListTag(10,List.of(frame)),null));
        eq(framed.literalBoundarySource(),false);eq(framed.replaceableFrameSource(),false);
        eq(framed.dryRasterSource(),false);eq(StockSavedMapDecorations.readDirect(framed.contents()),null);
    }
    private static void defaultBinTable(){
        var source=data(END,16,true,null);int step=0;
        var ops=new ArrayList<BlockPos>();
        for(int n=0;n<11;n++)ops.add(new BlockPos(n*3,39,2+n));
        ops.add(KEEP);ops.add(KEEP);ops.add(CHANGE);ops.add(new BlockPos(0,39,2));
        ops.add(RED);ops.add(new BlockPos(12,39,6));ops.add(new BlockPos(0,39,2));
        ops.add(CHANGE);ops.add(KEEP);ops.add(RED);ops.add(new BlockPos(12,39,6));
        for(var at:ops){
            boolean prior=source.bannerAt(at)!=null;
            source=source.toggleLiteralBanner(at,1,null);if(source==null)throw new AssertionError("unproved witness");
            var line=new StringBuilder("step ").append(++step).append(prior?" - ":" + ").append(at.x()).append(',').append(at.y()).append(',').append(at.z());
            if(source.contents().banners() instanceof ListTag rows)for(var r:rows.elements()){
                int[] p=((IntArrayTag)((CompoundTag)r).children().get("pos")).value();
                line.append(' ').append(p[0]).append(',').append(p[1]).append(',').append(p[2]);
            }
            System.out.println(line);
        }
    }
    private static BlockPos at(Tag raw){
        int[] p=((IntArrayTag)((CompoundTag)raw).children().get("pos")).value();return new BlockPos(p[0],p[1],p[2]);
    }
    private static void indexLine(int step,String op,BlockPos at,StockMapScaling.MapData source){
        var line=new StringBuilder("step ").append(step).append(' ').append(op).append(' ');
        if(at==null)line.append('-');else line.append(at.x()).append(',').append(at.y()).append(',').append(at.z());
        line.append(' ').append(source.contents().bannerIndex().capacity());
        for(var raw:source.contents().bannerIndex().rows()){
            var p=at(raw);line.append(' ').append(p.x()).append(',').append(p.y()).append(',').append(p.z());
        }
        System.out.println(line);
    }
    private static void resizeBannerTable(){
        var source=data(END,16,false,true,null);var raw=wideRows(257).elements();int step=0;
        for(var entry:raw){
            var at=at(entry);Tag name=((CompoundTag)entry).children().get("name");
            source=source.toggleLiteralBanner(at,0,name);if(source==null)throw new AssertionError("unproved insert");
            indexLine(++step,"+",at,source);
        }
        eq(source.contents().bannerIndex().capacity(),512);
        eq(source.toggleLiteralBanner(KEEP,11,new StringTag("keep")),null);
        for(int i=256;i>=12;i--){
            var entry=raw.get(i);var at=at(entry);Tag name=((CompoundTag)entry).children().get("name");
            source=source.toggleLiteralBanner(at,0,name);if(source==null)throw new AssertionError("unproved removal");
            indexLine(++step,"-",at,source);
        }
        eq(source.contents().bannerIndex().capacity(),512);
        // Cold data rehydrates the raw native packed row order into a
        // fresh default table. It does not silently retain the live cap.
        source=StockMapScaling.MapData.read(source.packedData());
        eq(source.contents().bannerIndex().capacity(),16);indexLine(++step,"R",null,source);
        for(int i=12;i<16;i++){
            var entry=raw.get(i);var at=at(entry);Tag name=((CompoundTag)entry).children().get("name");
            source=source.toggleLiteralBanner(at,0,name);if(source==null)throw new AssertionError("unproved cold insert");
            indexLine(++step,"+",at,source);
        }
        eq(source.contents().bannerIndex().capacity(),32);
        for(int i=0;i<16;i++){
            var entry=raw.get(i);var at=at(entry);Tag name=((CompoundTag)entry).children().get("name");
            source=source.toggleLiteralBanner(at,0,name);indexLine(++step,"-",at,source);
        }
        eq(source.contents().bannerIndex().capacity(),32);eq(source.contents().banners(),null);
        var entry=raw.get(0);source=source.toggleLiteralBanner(at(entry),0,((CompoundTag)entry).children().get("name"));
        indexLine(++step,"+",at(entry),source);eq(source.contents().bannerIndex().capacity(),32);
        source=source.toggleLiteralBanner(at(entry),0,((CompoundTag)entry).children().get("name"));
        indexLine(++step,"-",at(entry),source);
        source=StockMapScaling.MapData.read(source.packedData());
        eq(source.contents().bannerIndex().capacity(),0);indexLine(++step,"R",null,source);
        for(var collision:collisionRows().elements()){
            source=source.toggleLiteralBanner(at(collision),0,((CompoundTag)collision).children().get("name"));
            indexLine(++step,"+",at(collision),source);
        }
        eq(source.contents().bannerIndex().capacity(),16);
        for(int cap:List.of(32,64)){
            source=source.toggleLiteralBanner(KEEP,11,new StringTag("keep"));
            eq(source.contents().bannerIndex().capacity(),cap);eq(source.contents().bannerIndex().rows().size(),9);
            indexLine(++step,"+",KEEP,source);
            source=source.toggleLiteralBanner(KEEP,11,new StringTag("keep"));
            eq(source.contents().bannerIndex().capacity(),cap);eq(source.contents().bannerIndex().rows().size(),8);
            indexLine(++step,"-",KEEP,source);
        }
        eq(source.toggleLiteralBanner(KEEP,11,new StringTag("keep")).contents().bannerIndex().listOnly(),false);
        source=StockMapScaling.MapData.read(source.packedData());
        eq(source.contents().bannerIndex().capacity(),16);indexLine(++step,"R",null,source);
        // Separate collision-driven split where the incoming chain
        // breaks into both the low and high half; each keeps its
        // own original order. Cold deletion below threshold shrinks
        // only on the explicit re-read.
        for(var collision:collisionRows().elements()){
            source=source.toggleLiteralBanner(at(collision),0,((CompoundTag)collision).children().get("name"));
            indexLine(++step,"-",at(collision),source);
        }
        source=StockMapScaling.MapData.read(source.packedData());
        eq(source.contents().bannerIndex().capacity(),0);indexLine(++step,"R",null,source);
        var split=earlySplitRows().elements();
        for(var r:split){
            source=source.toggleLiteralBanner(at(r),0,((CompoundTag)r).children().get("name"));
            indexLine(++step,"+",at(r),source);
        }
        eq(source.contents().bannerIndex().capacity(),32);
        for(int i:List.of(0,1)){
            var r=split.get(i);source=source.toggleLiteralBanner(at(r),0,((CompoundTag)r).children().get("name"));
            indexLine(++step,"-",at(r),source);
        }
        eq(source.contents().bannerIndex().capacity(),32);
        source=StockMapScaling.MapData.read(source.packedData());
        eq(source.contents().bannerIndex().capacity(),16);indexLine(++step,"R",null,source);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--default-bin-table")){defaultBinTable();return;}
        if(args.length==1&&args[0].equals("--resize-banner-table")){resizeBannerTable();return;}
        bounded();literalBoundary(false);literalBoundary(true);var root=Files.createTempDirectory("stock-map-banner-use");
        try{
            physical(root.resolve("end-tracking"),END,true,12345L);
            removeColdBoundary(root.resolve("end-tracking"));physicalTreeBoundary(root.resolve("tree-boundary"));
            physical(root.resolve("end-untracked"),END,false,12345L);
            physical(root.resolve("nether-tracking"),NETHER,true,12345L);
            physical(root.resolve("nether-untracked"),NETHER,false,21474836480L);
            System.out.println("physical locked map banner use: 5 tracked/untracked End/Nether worlds, 47 main-hand source uses, including native tracked 257th list/tree boundary, counted-player refusal and cold above-limit removal, including exact early collision growth 16→32→64 and real tree insertion/removal, retained 11→13 and 255→256 growth, 12 actual holders; exact live half-block / cold anchor rotation, two authoritative/wrapping Nether clocks, missing-clock refusals, exact stats/checkpoint/rescue");}
        finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
