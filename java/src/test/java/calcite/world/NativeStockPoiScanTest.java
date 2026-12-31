package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native poi.scan, Pois.load/check and PoiChunk.write receipt.
 * Exercise the existing real physical terrain and POI repair owner. */
public final class NativeStockPoiScanTest {
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int[] POI=new int[21],DARK=new int[600],COUNTS={1,2,17,33,65,129,255,300};
    static {
        Arrays.fill(POI,-1);int dark=0;
        for(int id=0;id<PROPS.stateCount();id++){
            int t=StockPoiStates.type(id);
            if(t<0){if(dark<DARK.length)DARK[dark++]=id;}
            else if(POI[t]<0)POI[t]=id;
        }
        eq(dark,600);for(int id:POI)check(id>=0,"missing POI type");
    }
    record Scene(int id,int bottom,int sections,ChunkPos pos){}
    record Section(int y,boolean may,List<PoiChunkData.Record> points){}
    record Frame(Scene scene,List<Section> rows,byte[] before,byte[] after){}
    record Physical(Frame frame,Path terrain,Path poi,ChunkNbtDocument original,ChunkNbtDocument cold){}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    static void same(byte[] a,byte[] b,String what){
        if(!Arrays.equals(a,b)){
            if(a==null||b==null)throw new AssertionError(what+": missing bytes");
            int at=Arrays.mismatch(a,b);
            throw new AssertionError(what+" at "+at+" lengths "+a.length+"/"+b.length);
        }
    }
    static int word(DataInputStream in)throws IOException{return Integer.reverseBytes(in.readInt());}
    static byte[] blob(DataInputStream in)throws IOException{
        int n=word(in);check(n>=0&&n<16*1024*1024,"native blob");if(n==0)return null;
        byte[] raw=in.readNBytes(n);eq(raw.length,n);return raw;
    }
    static List<Frame> frames()throws IOException{
        try(var raw=Objects.requireNonNull(NativeStockPoiScanTest.class.getResourceAsStream("native-stock-poi-scan.bin.gz"));
            var in=new DataInputStream(new GZIPInputStream(raw))){
            eq(word(in),6);var out=new ArrayList<Frame>();
            for(int id=0;id<6;id++){
                var s=new Scene(word(in),word(in),word(in),new ChunkPos(word(in),word(in)));eq(s.id,id);
                var rows=new ArrayList<Section>();
                for(int i=0;i<s.sections;i++){
                    int y=word(in);eq(y,(s.bottom>>4)+i);boolean may=word(in)!=0;
                    int n=word(in);check(n>=0&&n<=4096,"native point count");
                    var points=new ArrayList<PoiChunkData.Record>();
                    for(int j=0;j<n;j++){
                        int x=word(in),py=word(in),z=word(in),kind=word(in),free=word(in);
                        var r=StockPoiStates.record(x,py,z,kind);eq(r.freeTickets(),free);points.add(r);
                    }
                    rows.add(new Section(y,may,List.copyOf(points)));
                }
                out.add(new Frame(s,List.copyOf(rows),blob(in),blob(in)));
            }
            eq(in.read(),-1);return out;
        }
    }
    static int dark(int count,int i,int s){return DARK[i<count?i:(i*17+(i>>3)*9+s)%count];}
    static int cell(int id,int s,int i){
        return switch(id){
            case 0->dark(COUNTS[s%8],i,s);
            case 1->s==0?POI[18]:s==1?(i%193==0?POI[(i/193)%21]:dark(17,i,s)):
                    s==2?(i==0?POI[13]:DARK[1]):dark(300,i,s);
            case 2->s==0&&i==0?POI[0]:s==1&&i==0?POI[13]:i%257==0?POI[(i/257+s)%21]:dark(COUNTS[s%8],i,s);
            case 3->s==5?(i==0?POI[13]:DARK[1]):s==6?dark(300,i,s):s==7?(i%271==0?POI[(i/271)%21]:DARK[1]):dark(s%3==0?2:1,i,s);
            case 4->s==0||s==64||s==253?(i%521==0?POI[(i/521+s)%21]:dark(33,i,s)):s==128?dark(300,i,s):dark(1,i,s);
            default->i%31==0?POI[(i/31+s)%21]:dark(new int[]{2,17,65,255}[s],i,s);
        };
    }
    static List<RuntimePalette> palettes(Scene scene,boolean narrow){
        var out=new ArrayList<RuntimePalette>();
        for(int s=0;s<scene.sections;s++){
            var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),cell(scene.id,s,0));
            for(int i=1;i<4096;i++){int v=cell(scene.id,s,i);if(v!=p.get(i))p.set(i,v);}
            if(narrow&&p.bits()==4){
                var d=p.pack();var keys=d.palette();
                if(keys.length>=2&&keys.length<=8)p=RuntimePalette.generatedBlocks(PROPS.stateCount(),keys,keys.length,4,d.data(),true);
            }
            if(scene.id==1&&s==2||scene.id==3&&s==5)p.set(0,DARK[1]); // stale named POI
            out.add(p);
        }
        return List.copyOf(out);
    }
    static StockPoiScan.Scanned scalar(RuntimePalette p,ChunkPos at,int sy){
        if(p==null)return new StockPoiScan.Scanned(false,List.of());
        var records=new ArrayList<PoiChunkData.Record>();
        if(p.counts().stream().anyMatch(c->StockPoiStates.type(c.value())>=0))
            for(int z=0;z<16;z++)for(int y=0;y<16;y++)for(int x=0;x<16;x++){
                int kind=StockPoiStates.type(p.get(x,y,z));if(kind<0)continue;
                records.add(StockPoiStates.record((at.x()<<4)+x,(sy<<4)+y,(at.z()<<4)+z,kind));
            }
        return new StockPoiScan.Scanned(!records.isEmpty()||p.bits()>8,List.copyOf(records));
    }
    static void compare(RuntimePalette p,Scene s,Section row){
        var got=StockPoiScan.scan(p,s.pos,row.y);
        eq(got,scalar(p,s.pos,row.y));eq(got.may(),row.may);eq(got.points(),row.points);
    }
    static ChunkNbtDocument terrain(Frame f,List<RuntimePalette> palettes){
        var s=f.scene;var c=new WorldChunk(s.bottom,s.sections,PROPS);
        var d=ChunkNbtDocument.createFull(s.pos,s.bottom>>4);
        for(int i=0;i<s.sections;i++){
            int y=(s.bottom>>4)+i;
            c.restoreSection(y<<4,palettes.get(i),null);
            d=d.withSection(c.copySectionPalettes(ChunkSectionNbt.create(y),R.blockStates(),R.biomes()));
        }
        return d;
    }
    static void put(Path dir,ChunkPos at,byte[] bytes)throws IOException{
        try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){file.write(at,bytes,AnvilCompression.DEFLATE,1);}
    }
    static byte[] read(Path dir,ChunkPos at)throws IOException{
        return VoidChunkFrontier.read(dir,at).orElse(null);
    }
    static Physical physical(Frame f,Path root,List<RuntimePalette> palettes)throws Exception{
        var terrainDir=root.resolve("region");var poiDir=root.resolve("poi");
        Files.createDirectories(terrainDir);Files.createDirectories(poiDir);
        var d=terrain(f,palettes);var pos=f.scene.pos;
        put(terrainDir,pos,d.bytes());
        if(f.before!=null)put(poiDir,pos,f.before);
        try(var file=AnvilRegionFile.openReadOnly(terrainDir,pos.regionX(),pos.regionZ())){
            var cold=ChunkNbtDocument.readFrom(file,pos).orElseThrow();
            same(cold.bytes(),d.bytes(),"cold terrain");
            return new Physical(f,terrainDir,poiDir,d,cold);
        }
    }
    static Optional<StockPoiUpdates.Plan> plan(Physical p)throws IOException{
        var s=p.frame.scene;
        return StockPoiUpdates.load(p.poi,s.pos,s.bottom>>4,s.sections,p.cold.sections());
    }
    static void repair(Physical p)throws Exception{
        var f=p.frame;var s=f.scene;
        same(read(p.poi,s.pos),f.before,"before source");
        var plan=plan(p);
        if(f.after==null){check(plan.isEmpty(),"global empty alone became dirty");same(read(p.poi,s.pos),f.before,"clean physical row");return;}
        var ready=plan.orElseThrow();same(ready.before(),f.before,"plan before");same(ready.after(),f.after,"native repaired bytes");
        same(read(p.poi,s.pos),f.before,"read-only prepare");
        ready.write(2,()->{});same(read(p.poi,s.pos),f.after,"actual cold repaired bytes");
        same(read(p.terrain,s.pos),p.original.bytes(),"terrain unchanged");
        check(plan(p).isEmpty(),"already valid cold POI was rewritten");
    }
    static void controls(){
        // A dark palette with a named but unused POI must not claim may;
        // a wide global palette with the same actual absence still may.
        var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),DARK[1]);
        p.set(0,POI[13]);p.set(0,DARK[1]);
        var pos=new ChunkPos(-1,-2);eq(StockPoiScan.scan(p,pos,0),scalar(p,pos,0));
        check(!StockPoiScan.scan(p,pos,0).may(),"stale named slot counted");
        for(int i=0;i<300;i++)p.set(i,DARK[i]);
        var g=StockPoiScan.scan(p,pos,0);check(g.may()&&g.points().isEmpty(),"empty global may");
        eq(g,scalar(p,pos,0));
    }
    public static void main(String[] args)throws Exception{
        boolean scans=args.length==0;
        var frames=frames();var dir=Files.createTempDirectory("native-stock-poi-scan");
        var digest=MessageDigest.getInstance("SHA-256");int sections=0,points=0,poiBytes=0,emptyGlobals=0;
        try{
            for(var f:frames){
                var palette=palettes(f.scene,false);var actual=physical(f,dir,palette);
                for(int i=0;i<f.scene.sections;i++){
                    var row=f.rows.get(i);
                    if(scans){compare(palette.get(i),f.scene,row);
                        compare(actual.cold.sections().get(i).palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow(),f.scene,row);}
                    sections++;points+=row.points.size();if(row.may&&row.points.isEmpty())emptyGlobals++;
                }
                if(scans&&(f.scene.id==1||f.scene.id==3)){
                    var narrow=palettes(f.scene,true);
                    for(int i=0;i<f.scene.sections;i++)compare(narrow.get(i),f.scene,f.rows.get(i));
                }
                repair(actual);
                if(f.before!=null){digest.update(f.before);poiBytes+=f.before.length;}
                if(f.after!=null){digest.update(f.after);poiBytes+=f.after.length;}
            }
            if(scans)controls();
            eq(sections,326);eq(points,4946);eq(poiBytes,263998);eq(emptyGlobals,6);
            String sha=HexFormat.of().formatHex(digest.digest());
            eq(sha,"193fb66742e633a886d7ab287e89c100f2e61fa98371c9fcaabaeed5a3187fea");
            System.out.println("6 native chunks, "+sections+" ordered scans, "+points+" points, "+emptyGlobals+" empty may rows, "+poiBytes+
                    " exact prior/repaired sidecar bytes; physical cold terrain and actual repair/reload SHA="+sha);
        }finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
