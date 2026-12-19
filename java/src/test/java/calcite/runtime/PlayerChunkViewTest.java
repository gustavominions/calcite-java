package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.PlayWorldPackets;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class PlayerChunkViewTest {
    static final ChunkPos ORIGIN=new ChunkPos(0,0);
    static final ChunkPacket.Light LIGHT=ChunkPacket.Light.fromLayers(List.of(),List.of());
    static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    static void require(boolean b){if(!b)throw new AssertionError();}
    static ChunkPacket small(ChunkPos c){return new ChunkPacket(c,List.of(),new byte[]{0},List.of(),LIGHT);}
    static List<ChunkPos> chunks(List<PlayerChunkView.Batch> b){return b.stream().flatMap(x->x.chunks().stream()).toList();}
    static PlayerChunkView view(PlayerChunkView.Rate rate, int distance){
        var v=new PlayerChunkView(c->Optional.of(small(c)),rate,PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        v.track(new PlayerChunkView.View(ORIGIN,distance),true);return v;
    }
    static void checkBatches(List<PlayerChunkView.Batch> list)throws Exception{
        for(var b:list){
            eq(b.packets().size(),b.chunks().size()+2);
            PlayWorldPackets.readBatchStart(b.packets().getFirst());
            eq(PlayWorldPackets.readBatchFinish(b.packets().getLast()),b.chunks().size());
            for(int i=0;i<b.chunks().size();i++)eq(ChunkPacket.decode(b.packets().get(i+1)).position(),b.chunks().get(i));
        }
    }
    // Exact independent pinned src/test/chunks.calx::vanilla_join capture; all 81 positions in four exact batches.
    static void vanillaJoin()throws Exception{
        String[] expected={
            "0,0 -1,0 0,-1 1,0 0,1 1,1 1,-1 -1,-1 -1,1",
            "2,0 0,-2 0,2 -2,0 2,1 -1,-2 -2,-1 -2,1 2,-1 1,2 1,-2 -1,2 -2,2 -2,-2 2,2 2,-2 0,-3 0,3 -3,0 3,0 1,3 -1,3 3,-1 3,1 -3,-1",
            "-1,-3 -3,1 1,-3 2,-3 3,2 -2,-3 2,3 -3,2 -3,-2 -2,3 3,-2 -4,0 4,0 0,-4 0,4 -4,1 4,1 -1,-4 1,4 1,-4 4,-1 -4,-1 -1,4 -3,-3 3,3",
            "-3,3 3,-3 4,2 -2,-4 -2,4 4,-2 2,4 -4,2 2,-4 -4,-2 3,-4 -4,-3 -3,4 -3,-4 -4,3 4,3 4,-3 3,4 4,4 4,-4 -4,-4 -4,4"};
        var sender=view(PlayerChunkView.Rate.vanilla(),3);
        for(int n=0;n<expected.length;n++){
            String line=expected[n];
            var batch=sender.next(ORIGIN,false);eq(batch.size(),1);checkBatches(batch);
            eq(String.join(" ",chunks(batch).stream().map(p->p.x()+","+p.z()).toList()),line);
            if(n==0)require(sender.next(ORIGIN,false).isEmpty());
            sender.batchReceived(PlayWorldPackets.writeBatchAcknowledged(25));
        }
        require(sender.next(ORIGIN,false).isEmpty());
        var east=new ChunkPos(1,0);
        var delta=sender.track(new PlayerChunkView.View(east,3),true);
        eq(delta.newCenter(),Optional.of(east));eq(delta.forgotten().size(),9);
        eq(PlayWorldPackets.readChunkCenter(delta.packets().getFirst()),new PlayWorldPackets.ChunkCenter(1,0));
        var forgotten=delta.packets();
        eq(forgotten.size(),1+delta.forgotten().size());
        for(int i=1;i<forgotten.size();i++)eq(PlayWorldPackets.readForgetChunk(forgotten.get(i)),delta.forgotten().get(i-1));
        var got=chunks(sender.next(east,false));eq(got.size(),9);require(got.stream().allMatch(c->c.x()==5));
        var again=new ChunkPos(2,1);
        require(sender.sent(again));sender.readyAgain(again);sender.readyAgain(new ChunkPos(-6,0));
        require(!sender.sent(again)&&sender.pending(again));
        sender.batchReceived(25);eq(chunks(sender.next(east,false)),List.of(again));
    }
    static void shapesAndWindow()throws Exception{
        eq(new PlayerChunkView.View(ORIGIN,10).chunks().size(),473);
        eq(new PlayerChunkView.View(ORIGIN,32).chunks().size(),3725);
        var v=view(PlayerChunkView.Rate.calcite(),20);
        eq(chunks(v.next(ORIGIN,false)).size(),9);eq(v.unacknowledged(),1);
        require(v.next(ORIGIN,false).isEmpty());v.batchReceived(100);
        var next=v.next(ORIGIN,false);eq(next.size(),8);eq(chunks(next).size(),100);
        eq(next.stream().map(b->b.chunks().size()).toList(),List.of(13,13,13,13,12,12,12,12));
        eq(v.next(ORIGIN,false).size(),2);eq(v.unacknowledged(),10);
        require(v.next(ORIGIN,false).isEmpty());
        for(int i=0;i<10;i++)v.batchReceived(3);
        eq(v.next(ORIGIN,false).size(),3);
        v.batchReceived(Float.NaN);eq(v.desiredPerTick(),.01f);
        eq(PlayerChunkView.negotiatedRadius(1,10,0),2);
        eq(PlayerChunkView.negotiatedRadius(11,10,0),10);
        eq(PlayerChunkView.negotiatedRadius(8,12,6),6);
        var never=new PlayerChunkView(c->Optional.empty(),PlayerChunkView.Rate.vanilla(),4096);
        never.track(new PlayerChunkView.View(ORIGIN,2),true);
        require(never.next(ORIGIN,false).isEmpty());
        eq(never.track(new PlayerChunkView.View(new ChunkPos(10,10),2),true).forgotten().size(),49);
        require(never.track(new PlayerChunkView.View(new ChunkPos(-10,-10),2),false).forgotten().isEmpty());
    }
    static void storedAnvil()throws Exception{
        Path temp=Files.createTempDirectory("calcite-view-staging-test");
        try {
            var metadata = new SavedChunkFeed.Dimension(-64, 1, true);
            var data=new LinkedHashMap<>(ChunkNbtDocument.createFull(ORIGIN,-4).tag().children());
            data.put("isLightOn",new NbtCodec.ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(temp,0,0,true)){
                file.write(ORIGIN,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(data))),AnvilCompression.DEFLATE);
                var broken=new ChunkPos(1,0);var bad=new LinkedHashMap<>(ChunkNbtDocument.createFull(broken,-4).tag().children());
                file.write(broken,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(bad))),AnvilCompression.DEFLATE);
            }
            var feed=SavedChunkFeed.vanilla(temp,metadata,(c,e)->Optional.empty());
            try(var source=new SavedChunkViewSource(feed,2)){
                var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                view.track(new PlayerChunkView.View(ORIGIN,2),true);
                require(view.next(ORIGIN,false).isEmpty());
                var sent=new ArrayList<ChunkPos>();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                while(System.nanoTime()<end){
                    source.pump(view,2);require(source.buffered()<=2);
                    var batches=view.next(ORIGIN,false);
                    if(!batches.isEmpty()){checkBatches(batches);sent.addAll(chunks(batches));view.batchReceived(25);}
                    if(view.sent(ORIGIN)&&source.failure(new ChunkPos(1,0)).isPresent()&&source.failure(new ChunkPos(0,1)).isPresent())break;
                    Thread.sleep(2);
                }
                eq(sent,List.of(ORIGIN));
                eq(source.failure(new ChunkPos(0,1)).orElseThrow().kind(),SavedChunkViewSource.FailureKind.MISSING);
                eq(source.failure(new ChunkPos(1,0)).orElseThrow().kind(),SavedChunkViewSource.FailureKind.UNSENDABLE);
            }
        }finally{
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    public static void main(String[] args)throws Exception{
        vanillaJoin();shapesAndWindow();storedAnvil();
        System.out.println("Player view: 81 exact pinned vanilla chunk positions, batch windows, view movement/resend, bounded real Anvil feed passed");
    }
}
