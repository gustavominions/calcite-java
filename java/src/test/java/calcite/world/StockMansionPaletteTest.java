package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native 26.4.1 storage rooms. The order of fluid ticks survives terrain saves. */
public final class StockMansionPaletteTest {
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private record Witness(ByteBuffer src,ByteArrayOutputStream out){
        void word(int v,String label){
            out.write(v);out.write(v>>>8);out.write(v>>>16);out.write(v>>>24);
            if(src!=null){int expected=src.getInt();if(expected!=v)throw new AssertionError(label+": "+expected+" != "+v);}
        }
        void rows(List<CompoundTag> list,String label)throws Exception{
            var value=new ListTag(list.isEmpty()?0:10,new ArrayList<Tag>(list));
            byte[] bytes=NbtCodec.writeNetwork(StockMansionMarkerOwnerTest.canonical(value));
            if(src!=null){byte[] raw=new byte[src.getInt()];src.get(raw);
                check(Arrays.equals(bytes,NbtCodec.writeNetwork(StockMansionMarkerOwnerTest.canonical(NbtCodec.readNetwork(raw)))),label);}
            int n=bytes.length;out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);out.write(bytes);
        }
    }
    private static void cold(Path dir,FeatureRegion r,ChunkPos pos,long seed)throws Exception {
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var p=ChunkProperties.vanilla26_4_1();
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,p.biomeCount(),VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:plains")));
        var empty=new CompoundTag(Map.of());var meta=new CompoundTag(Map.of("starts",empty,"References",empty));
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var q=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var near:FeatureDependencyPlan.window(at,1))q.put(near,Collections.nCopies(6,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var h=FeatureRegion.handoffPrepared(at,c,seed,q);
            all.put(at,new FreshStockDecoration.Column(h.terrain(),h.ticks(),meta,FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var doc=FreshStockLighting.finishStorage(pos,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        try(var mca=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){doc.writeTo(mca,AnvilCompression.DEFLATE,123);}
        try(var mca=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){
            byte[] bytes=mca.read(pos).orElseThrow();check(Arrays.equals(doc.bytes(),bytes),"cold terrain bytes");
            var decoded=ChunkNbtDocument.read(bytes);check(SavedChunkTicks.WORLDGEN.read(pos,decoded.tag()).equals(all.get(pos).ticks()),"cold ordered ticks");
            var placed=all.get(pos).blockEntities();check(new ListTag(placed.isEmpty()?0:10,new ArrayList<Tag>(placed)).equals(decoded.tag().children().get("block_entities")),"cold block entity order");
            var physical=SavedChunkFeed.decodeStock(decoded,new SavedChunkFeed.Dimension(0,6,true)).world();
            var c=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)check(physical.block(x,y,z)==c.blocks[y*256+z*16+x],"cold block");
        }
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||jar==null)StandaloneSkip.missing("stock feature facts and template bundle");
        var f=FeatureFacts.open(Path.of(ff));var ts=StockStructureTemplates.open(Path.of(jar));
        if(args.length>1)throw new IllegalArgumentException("expected at most one native frame");
        var w=new Witness(args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null,new ByteArrayOutputStream());
        int count=0,fluid=0,be=0;var dir=Files.createTempDirectory("mansion-palette");
        try{
            for(String n:List.of("1x2_a9","2x2_a2"))for(long[] v:new long[][]{{0,0,1},{-17,3,47}})for(int turn=0;turn<4;turn++)for(int mirror=0;mirror<3;mirror++){
                int cx=(int)v[0],cz=(int)v[1];long seed=v[2];var pos=new ChunkPos(cx,cz);
                var r=StockMansionMarkerOwnerTest.region(f,cx,cz,seed,seed==47?0:60);
                var piece=StockMansionMarkerOwnerTest.piece(ts.template("minecraft:woodland_mansion/"+n),n,cx,cz,turn,mirror);
                var random=WorldgenRandom.xoroshiro(27);
                new StructureTemplatePlacement(ts,f,r,cx,cz).place(piece,random,new FeatureRegion.Pos(cx<<4,50,cz<<4));
                var c=r.chunk(cx<<4,cz<<4);String id=n+"/"+pos+"/"+turn+"/"+mirror;
                String stateLabel=id+" state";for(int state:c.blocks)w.word(state,stateLabel);
                for(var q:List.of(c.blocksScheduled,c.fluidsScheduled)){
                    w.word(q.size(),id+" tick count");
                    for(var t:q.values())for(int k:new int[]{t.kind(),t.pos().x(),t.pos().y(),t.pos().z(),t.priority()})w.word(k,id+" tick order");
                }
                for(var marks:c.post){w.word(marks.size(),id+" post count");for(int m:marks)w.word(m,id+" post order");}
                var tags=FeatureRegion.blockEntityTags(c);w.rows(tags,id+" block entities");
                w.word(random.nextInt(),id+" caller rng");w.word(r.regionRandom().nextInt(),id+" region rng");w.rows(FeatureRegion.entityTags(pos,c),id+" entities");
                cold(dir,r,pos,seed);fluid+=c.fluidsScheduled.size();be+=tags.size();count++;
            }
            if(w.src!=null)check(!w.src.hasRemaining(),"trailing native");
        }finally{try(var rows=Files.walk(dir)){for(var p:rows.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(w.out.toByteArray()));
        check(count==48&&fluid==16092&&be==1632&&w.out.size()==5221728&&sha.equals("d980dd35680ec21184c22a12077d67d2dc808577d2f25fb1e64b306cdc617796"),"pinned native rooms: "+sha);
        String room="minecraft:woodland_mansion/1x2_a9";var a=ts.template(room);var rows=a.placementPalette(0,f);
        check(rows==a.placementPalette(0,f),"retained view");
        try{rows.set(0,rows.get(0));throw new AssertionError("mutable placement view");}catch(UnsupportedOperationException expected){}
        var b=ts.detachedWorker().template(room);check(a!=b&&rows!=b.placementPalette(0,f)&&rows.equals(b.placementPalette(0,f)),"detached worker ownership");
        System.out.printf("%d real mansion rooms, %d ordered fluid ticks, %d block entities, %d native bytes sha256 %s%n",count,fluid,be,w.out.size(),sha);
    }
}
