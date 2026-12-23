package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ResidentShulkerLidsTest {
    private static final String[] DIR={"down","up","north","south","west","east"};
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos BOX=new BlockPos(4,8,8),BLOCKED=new BlockPos(12,8,8);
    private static final BlockPos FIRST=new BlockPos(8,8,4),SECOND=new BlockPos(12,8,4);
    private static final Set<BlockPos.ChunkPos> TICK=Set.of(BOX.chunk());
    private static final String[] TYPES={"pig","chicken","sheep","cow","mooshroom","zombie","blaze"};
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String n){return R.blockStates().decode(new StringTag("minecraft:"+n));}
    private static int state(String n,String face){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+n),"properties",
                new CompoundTag(Map.of("facing",new StringTag(face))))));
    }
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static FreshStockLighting.Full column(){
        var states=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        var ent=new ArrayList<Tag>();var cells=new LinkedHashMap<BlockPos,Integer>();
        for(var pos:List.of(BOX,BLOCKED,FIRST,SECOND)){
            cells.put(pos,state(pos.equals(FIRST)?"shulker_box":pos.equals(SECOND)?"blue_shulker_box":"red_shulker_box",pos.equals(SECOND)?"west":"east"));
            cells.put(pos.offset(0,-1,0),id("stone"));cells.put(pos.offset(1,-1,0),id("stone"));
            ent.add(new CompoundTag(Map.of("id",new StringTag("minecraft:shulker_box"),"x",new IntTag(pos.x()),
                    "y",new IntTag(pos.y()),"z",new IntTag(pos.z()))));
        }
        cells.put(BLOCKED.offset(1,0,0),id("stone"));
        cells.forEach((p,v)->{palette.set(p.x(),p.y(),p.z(),v);column.setBlock(p.x(),p.y(),p.z(),v);});
        var doc=ChunkNbtDocument.createFull(CENTER,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,ent));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(CENTER,column,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static boolean open(StockPlayInventoryOwner player,LivePlayWorld owner,BlockPos at)throws Exception{
        return player.openStorage(owner,List.of(at),StockStorageMenu.Kind.SHULKER,()->true,ignored->{});
    }
    private static void close(StockPlayInventoryOwner player,int id)throws Exception{
        player.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(id),ignored->{});
    }
    private static void feedback(LivePlayWorld owner)throws Exception{
        var packets=new LiveBlockPublications();var random=new Random(42);
        var alice=new StockPlayInventoryOwner(null,0,()->true);var bob=new StockPlayInventoryOwner(null,0,()->true);
        var other=new StockPlayInventoryOwner(null,0,()->true);String dim="minecraft:overworld";
        owner.lids.feedback(packets,dim,random,LiveBlockPublications.soundSeeds());
        check(open(alice,owner,FIRST)&&open(other,owner,SECOND)&&open(bob,owner,FIRST),"two box owners");
        close(bob,1);owner.lids.runEvents(Set.of());
        var result=new ArrayList<>(packets.drain());check(result.size()==2,"only opening sounds before eligible block events");
        owner.lids.runEvents(TICK);result.addAll(packets.drain());
        close(alice,1);close(other,1);owner.lids.runEvents(TICK);result.addAll(packets.drain());
        // Running Calx: duplicate same-tick 1 is not requeued after 2, even across another box.
        int[] x={8,12,8,12,8,12,8,12},count={-1,-1,1,1,2,-1,1,0};
        int[] pitches={1064896143,1063767207,1064821753};
        long[] seeds={-2152535657050944081L,7960286522194355700L,487617019471545679L};
        int sounds=0;check(result.size()==8,"native eight heard packets");
        for(int i=0;i<8;i++){
            var publication=result.get(i);var at=publication.effect();
            check(publication.dimension().equals(dim),"dimension");
            if(count[i]==-1){
                var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(publication.body());
                var id=ScalarItemStacks.builtin().stockSoundId("minecraft:block.shulker_box."+(sounds<2?"open":"close"));
                check(sound.holder().equals(new PlaySoundPackets.Registered(id))&&sound.source()==PlaySoundPackets.Source.BLOCKS
                        &&sound.volume()==.5F&&Float.floatToRawIntBits(sound.pitch())==pitches[sounds]&&sound.seed()==seeds[sounds],"sound "+i);
                check(sound.position().equals(PlaySoundPackets.Position.fromBlocks(x[i]+.5,8.5,4.5))
                        &&at.equals(new calcite.game.Vec3(x[i]+.5,8.5,4.5))&&publication.radius()==16,"sound range "+i);
                sounds++;
            }else{
                var block=PlayBlockEventPacket.decode(publication.body());
                check(block.first()==1&&block.second()==count[i]&&block.blockId()==(x[i]==8?745:757)
                        &&block.position().equals(new calcite.world.BlockPos(x[i],8,4)),"event "+i);
                check(at.equals(new calcite.game.Vec3(x[i],8,4))&&publication.radius()==64,"event origin "+i);
            }
        }
    }
    private static List<Integer> counts(LiveBlockPublications packets)throws Exception{
        var out=new ArrayList<Integer>();
        for(var p:packets.drain())if(p.radius()==64){
            var event=PlayBlockEventPacket.decode(p.body());
            check(event.first()==1&&event.position().pack()==FIRST.pack(),"stock shulker event");
            out.add(event.second());
        }
        return out;
    }
    private static void closeModes(LivePlayWorld owner)throws Exception{
        var packets=new LiveBlockPublications();
        owner.lids.feedback(packets,"minecraft:overworld",new Random(42),LiveBlockPublications.soundSeeds());
        var modes=List.of(Mode.SURVIVAL,Mode.SPECTATOR);
        for(var initial:modes)for(var finalMode:modes){
            owner.lids.unload(CENTER);
            var alex=new StockPlayInventoryOwner(null,0,()->true);
            var steve=new StockPlayInventoryOwner(null,0,()->true);
            var mode=new Mode[]{initial};
            steve.withMode(()->mode[0]);
            check(open(alex,owner,FIRST),"first opener");owner.lids.runEvents(TICK);
            check(counts(packets).equals(List.of(1)),"first physical count");
            check(open(steve,owner,FIRST),"second menu");owner.lids.tick(TICK);
            check(counts(packets).equals(initial==Mode.SPECTATOR?List.of():List.of(2)),"open uses initial mode");
            mode[0]=finalMode;close(steve,1);owner.lids.runEvents(TICK);
            var wanted=finalMode==Mode.SPECTATOR?List.of():List.of(initial==Mode.SPECTATOR?0:1);
            check(counts(packets).equals(wanted),"close uses current mode: "+initial+" -> "+finalMode);
            close(alex,1);owner.lids.runEvents(TICK);packets.drain();
        }
        owner.lids.unload(CENTER);
        var steve=new StockPlayInventoryOwner(null,0,()->true);
        var mode=new Mode[]{Mode.SPECTATOR};steve.withMode(()->mode[0]);
        check(open(steve,owner,FIRST),"spectator alone");owner.lids.tick(TICK);packets.drain();
        mode[0]=Mode.SURVIVAL;close(steve,1);owner.lids.runEvents(TICK);
        check(counts(packets).equals(List.of(255)),"negative count narrowed to native event byte");
        check(open(steve,owner,FIRST),"reopen after negative");owner.lids.runEvents(TICK);
        check(counts(packets).equals(List.of(1)),"next start resets negative count");
        var stale=steve;
        int state=owner.state(FIRST).orElseThrow();
        owner.lids.changed(FIRST.pack(),state,0);owner.lids.changed(FIRST.pack(),0,state);
        var fresh=new StockPlayInventoryOwner(null,0,()->true);
        check(open(fresh,owner,FIRST),"replacement owner");
        close(stale,2);owner.lids.runEvents(TICK);
        check(counts(packets).equals(List.of(1)),"stale menu must not close its replacement");
        close(fresh,1);owner.lids.runEvents(TICK);packets.drain();
        owner.lids.unload(CENTER);
    }
    private static void states(){
        int boxes=0;
        for(int s=0;s<R.blockStates().size();s++)if(ResidentSpawnPosition.lidded(s)){
            boxes++;
            check(ResidentSpawnPosition.lidSupport(s,false)&&ResidentSpawnPosition.lidSupport(s,true)==R.commandText(s).endsWith("=down]"),"native lid "+s);
        }
        check(boxes==102,"17 colors x 6 directions");
        for(String side:DIR){
            var b=LiveShulkerLids.box(state("shulker_box",side),.5F);
            int a=switch(side){case "east","west"->0;case "up","down"->1;default->2;};
            boolean low=side.equals("west")||side.equals("down")||side.equals("north");
            for(int axis=0;axis<3;axis++)check(b.lo(axis)==(a==axis&&low?-.25:0)&&b.hi(axis)==(a==axis&&!low?1.25:1),"lid geometry "+side);
        }
    }
    public static void main(String[] args)throws Exception{
        states();var full=column();
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return CENTER.equals(p)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("new chunk");}
        };
        var names=new SavedChunkTicks.Names(){public int id(String s){throw new AssertionError();}public String name(int i){throw new AssertionError();}};
        try(var workers=Executors.newSingleThreadExecutor()){var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError();},
                workers,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false));
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.PREGEN,33))));
            level.startWork(CENTER,true);workers.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(CENTER,false);
            var owner=new LivePlayWorld(level,false,e->{});
            var world=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,256,owner,false,true);
            var fluid=new LiveFluidWorld(owner,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(1),1,2,false,false,false);
            var redstone=new LiveBlockUpdates(owner,n->R.blockType(R.blockStates().decode(new StringTag(n))),fluid,32);
            var a=new StockPlayInventoryOwner(null,0,()->true);var b=new StockPlayInventoryOwner(null,0,()->true);
            var spectator=new StockPlayInventoryOwner(null,0,()->true);spectator.withMode(()->Mode.SPECTATOR);
            check(!open(a,owner,BLOCKED),"blocked lid");check(open(spectator,owner,BLOCKED),"spectator menu");close(spectator,1);
            check(!owner.lids.present(),"spectator did not animate");
            var changes=new ArrayList<Integer>();owner.lids.neighbors((p,s)->{check(p.equals(BOX),"wrong changed lid");changes.add(s);});
            var digest=MessageDigest.getInstance("SHA-256");
            for(int tick=0;tick<35;tick++){
                if(tick==0||tick==18)check(open(a,owner,BOX),"first opener");
                if(tick==2)check(open(b,owner,BOX),"second opener");
                if(tick==4)close(b,1);
                if(tick==13)close(a,1);
                if(tick==21)close(a,2);
                if(tick==0){owner.lids.tick(Set.of());check(owner.lids.phase(BOX)==0,"non-ticking column consumed queued event");}
                owner.lids.tick(TICK);
                float progress=owner.lids.progress(BOX);int phase=owner.lids.phase(BOX);
                check(world.spawnOriginOpen(BOX)==(progress>0),"origin uses lid progress, not phase");
                check(redstone.conductor(owner.state(BOX).orElseThrow(),BOX)==(progress<=0),"live redstone uses the same shape");
                digest.update((phase+" "+Float.floatToRawIntBits(progress)+"\n").getBytes(StandardCharsets.US_ASCII));
                for(String n:TYPES){
                    String type="minecraft:"+n;
                    check(world.spawnPosition(type,BOX)==(progress>0),"feet "+n);
                    check(world.spawnPosition(type,BOX.offset(0,1,0))==(phase==0),"floor "+n);
                    check(!world.canSpawnBody(BOX,.8,.8),"body in box "+n);
                    check(world.canSpawnBody(BOX.offset(1,0,0),.5,.8)==(.5F*progress<=.25+1e-7),"neighbor "+n);
                }
            }
            String hex=HexFormat.of().formatHex(digest.digest());
            check(hex.equals("4377592e97b80eabcc98b3f1e7cac27801b31b28707d52fef9f7c1c9e2a42ad6"),"35 native opener ticks: "+hex);
            check(!owner.lids.present(),"closed entry retained");
            check(changes.size()==4&&changes.stream().allMatch(v->v==state("red_shulker_box","east")),"start/end neighbor updates: "+changes.size());
            owner.lids.neighbors((pos,state)->{});
            feedback(owner);
            closeModes(owner);
            check(open(a,owner,BOX),"pre-unload opener");owner.lids.tick(TICK);
            level.close();check(!owner.lids.present(),"FULL release retained stale opener");
            close(a,3);check(!owner.lids.present(),"stale menu reactivated retired lid");
        }
        System.out.println("shulker spawn: 102 stock states, 7 resident types, 35 native opener ticks, 8 native heard packets, current-mode close matrix and retirement");
    }
}
