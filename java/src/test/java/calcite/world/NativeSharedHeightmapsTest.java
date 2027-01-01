package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Actual native six-map share/detach/lazy and raw packed-word equality. */
public final class NativeSharedHeightmapsTest {
    private static final int[] SECTIONS={1,2,4,8,16,24,32,67,128,254};
    private static final String NATIVE_SHA="be718c61c283263ce90350e7406a6d75f4871e5543235b2e5008b9781a42b7e5";
    private static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final WorldChunk.Heightmap[] MAPS=WorldChunk.Heightmap.values();
    private static final int[] IDS=Arrays.stream(new String[]{"air","stone","dirt","oak_leaves","water","torch","cave_air","void_air","glass"})
            .mapToInt(s->REG.blockStates().decode(new StringTag("minecraft:"+s))).toArray();
    private static WorldChunk fresh(int bottom,int sections,boolean candidate){
        return new WorldChunk(bottom,sections,PROPS,PROPS.plainsBiome(),candidate);
    }
    private static void snapshot(DataOutputStream out,WorldChunk c)throws IOException{
        for(var kind:MAPS){
            for(int col=0;col<256;col++)out.writeInt(c.height(kind,col&15,col>>4));
            long[] words=c.heightWords(kind);out.writeInt(words.length);for(long w:words)out.writeLong(w);
        }
    }
    private static long[] raw(int h,int style,boolean dirty){
        int bits=32-Integer.numberOfLeadingZeros(h),each=64/bits;
        long[] words=new long[(256+each-1)/each];
        for(int col=0;col<256;col++){
            int value=switch(style){case 0->0;case 1->h/2;case 2->(col*7+3)%(h+1);default->3;};
            int w=col/each;words[w]|=(long)value<<((col-w*each)*bits);
        }
        if(dirty)for(int w=0;w<words.length;w++){
            int used=Math.min(256-w*each,each)*bits;
            if(used<64)words[w]|=-1L<<used;
        }
        return words;
    }
    private static void install(WorldChunk c,int h){
        c.setHeightWords(MAPS[0],raw(h,0,true));
        c.setHeightWords(MAPS[1],raw(h,1,true));
        c.setHeightWords(MAPS[3],raw(h,2,true));
        c.setHeightWords(MAPS[5],raw(h,3,false));
    }
    private static void same(DataOutputStream out,WorldChunk a,WorldChunk b)throws IOException{
        boolean eq=a.matchesUniformGround(b);
        check(eq==b.matchesUniformGround(a),"heightmap equality not symmetric");
        out.writeInt(eq?1:0);
    }
    private static void edit(DataOutputStream out,WorldChunk c,int x,int y,int z,int s)throws IOException{
        int old=c.setBlock(x,y,z,s);out.writeInt(old);out.writeInt(c.block(x,y,z));
        for(var kind:MAPS)out.writeInt(c.height(kind,x,z));
    }
    private static void primeFlat(WorldChunk c){
        int[] states=new int[c.sectionCount()*4096];int at=0;
        for(int y=c.minY();y<c.maxYExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)states[at++]=c.block(x,y,z);
        c.primeStockFinals(states);
    }
    private static ChunkNbtDocument document(ChunkPos pos,WorldChunk c){
        var doc=ChunkNbtDocument.createFull(pos,c.minY()>>4);
        for(int sy=c.minY()>>4;sy<c.maxYExclusive()>>4;sy++)
            doc=doc.withSection(c.copySectionPalettes(ChunkSectionNbt.create(sy),REG.blockStates(),REG.biomes()));
        var fields=new LinkedHashMap<>(doc.tag().children());var maps=new LinkedHashMap<String,Tag>();
        for(var kind:MAPS)maps.put(kind.name(),new LongArrayTag(c.heightWords(kind)));
        fields.put("Heightmaps",new CompoundTag(maps));fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("fixture_marker",new IntTag(c.sectionCount()));return doc.withTag(new CompoundTag(fields));
    }
    private static void sameMaps(WorldChunk expected,WorldChunk actual){
        for(var kind:MAPS){
            check(Arrays.equals(expected.heightWords(kind),actual.heightWords(kind)),"raw packed height words differ");
            for(int col=0;col<256;col++)check(expected.height(kind,col&15,col>>4)==actual.height(kind,col&15,col>>4),"logical height differs");
        }
    }
    private static String cold(Path regions,ChunkPos pos,WorldChunk body,boolean candidate)throws Exception{
        var doc=document(pos,body);byte[] before=doc.bytes();
        try(var f=AnvilRegionFile.open(regions,pos.regionX(),pos.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,17);}
        ChunkNbtDocument disk;
        try(var f=AnvilRegionFile.openReadOnly(regions,pos.regionX(),pos.regionZ())){disk=ChunkNbtDocument.read(f.read(pos).orElseThrow());}
        check(Arrays.equals(before,disk.bytes()),"physical NBT changed");
        var existing=SavedChunkFeed.decodeStockForLighting(disk,new SavedChunkFeed.Dimension(body.minY(),body.sectionCount(),true)).world();
        var maps=(CompoundTag)disk.tag().children().get("Heightmaps");
        var re=fresh(body.minY(),body.sectionCount(),candidate);
        for(var section:disk.sections())re.restoreSection(section.y()*16,
                section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow(),
                section.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow());
        for(var kind:MAPS){
            long[] words=((LongArrayTag)maps.children().get(kind.name())).value();
            check(Arrays.equals(words,body.heightWords(kind)),"cold raw map differs");
            re.setHeightWords(kind,words);
            // Existing production read loads only the four live maps.
            // The fixture explicitly restores the verified WG entries; no
            // ordinary persistence/decoder behavior has changed.
            if(kind==MAPS[0]||kind==MAPS[2])existing.setHeightWords(kind,words);
            else check(Arrays.equals(words,existing.heightWords(kind)),"ordinary cold live map differs");
        }
        sameMaps(body,existing);sameMaps(body,re);
        // Ordinary disk packing relists stale live palette slots. Prove
        // cold logical terrain/biomes and raw heightmaps, not packet palette
        // identity that the existing saver intentionally does not retain.
        for(int i=0;i<body.sectionCount();i++)check(body.counts(i).equals(re.counts(i)),"cold section counts differ");
        for(int y=body.minY();y<body.maxYExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            check(body.block(x,y,z)==re.block(x,y,z)&&body.biome(x,y,z)==re.biome(x,y,z),"cold terrain/biome cell differs");
        }
        var copied=re.copyUniformGround();
        sameMaps(body,copied);
        if(candidate)check(re.sharesNativeHeightmaps(copied),"cold copy didn't share exact maps");
        return SavedWorldWritePlan.digest(before);
    }
    private record Result(byte[] witness,List<String> coldHashes){}
    private static Result run(Path root,boolean candidate,boolean log)throws Exception{
        Files.createDirectories(root);var coldHashes=new ArrayList<String>();
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        out.writeInt(IDS.length);for(int state:IDS){out.writeInt(state);out.writeInt(PROPS.heightMask(state));}
        out.writeInt(SECTIONS.length);
        int row=0;
        for(int sections:SECTIONS){
            int bottom=-((sections+1)/2)*16,h=sections*16,top=bottom+h-1;
            out.writeInt(bottom);out.writeInt(sections);
            var c=fresh(bottom,sections,candidate);
            if(candidate)check(c.nativeHeightmapSlots()==4,"fresh native WG maps not lazy");
            snapshot(out,c);
            var a=c.copyUniformGround();var b=c.copyUniformGround();
            if(candidate){
                check(c.sharesNativeHeightmaps(a)&&a.sharesNativeHeightmaps(b),"fresh immutable share missing");
                check(b.nativeHeightmapSlots()==4,"copy eagerly allocated WG maps");
                try{a.setHeightWords(MAPS[0],new long[1]);throw new AssertionError("invalid packed length accepted");}
                catch(IllegalArgumentException expected){}
                check(a.sharesNativeHeightmaps(c),"invalid input changed existing owner");
            }
            same(out,c,a);same(out,c,b);
            install(a,h);
            if(candidate)check(!a.sharesNativeHeightmaps(c)&&c.sharesNativeHeightmaps(b)&&a.nativeHeightmapSlots()==5,"first write didn't detach complete owner or lazy WG");
            snapshot(out,a);snapshot(out,c);same(out,c,a);
            var a1=a.copyUniformGround();var a2=a.copyUniformGround();
            if(candidate)check(a.sharesNativeHeightmaps(a1)&&a1.sharesNativeHeightmaps(a2),"dirty raw maps not shared exactly");
            same(out,a,a1);same(out,a,a2);snapshot(out,a1);
            edit(out,a2,0,bottom,0,IDS[0]);
            if(candidate)check(a2.sharesNativeHeightmaps(a),"air no-op detached");
            edit(out,a1,15,top,15,IDS[1]);
            if(candidate)check(!a1.sharesNativeHeightmaps(a)&&a2.sharesNativeHeightmaps(a),"actual height mutation touched a sibling");
            edit(out,a1,15,top-1,15,IDS[3]);edit(out,a1,15,top-2,15,IDS[4]);
            edit(out,a1,15,top,15,IDS[2]);edit(out,a1,15,top,15,IDS[0]);
            edit(out,a1,0,bottom,0,IDS[1]);edit(out,a1,0,bottom+1,0,IDS[5]);edit(out,a1,15,top,15,IDS[6]);
            snapshot(out,a1);snapshot(out,a);snapshot(out,a2);same(out,a,a1);same(out,a,a2);
            a2.primeHeightmaps(Set.of(MAPS[0],MAPS[2],MAPS[4]));snapshot(out,a2);
            if(candidate)check(!a2.sharesNativeHeightmaps(a)&&a2.nativeHeightmapSlots()==5,"empty native prime did not retain lazy missing map");
            edit(out,a2,0,bottom,0,IDS[1]);edit(out,a2,15,top,15,IDS[3]);edit(out,a2,8,bottom+2,8,IDS[4]);edit(out,a2,14,top-1,15,IDS[8]);
            a2.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
            if(candidate)check(a2.nativeHeightmapSlots()==6,"nonempty native prime didn't materialize WG");
            snapshot(out,a2);snapshot(out,a);
            var frozen=a2.copyUniformGround();primeFlat(a2);
            if(candidate)check(!a2.sharesNativeHeightmaps(frozen),"flat prime mutated shared owner");
            snapshot(out,a2);snapshot(out,frozen);same(out,a2,frozen);
            b.setHeightWords(MAPS[2],raw(h,0,false));same(out,c,b);snapshot(out,b);
            b.setHeightWords(MAPS[2],raw(h,0,true));same(out,c,b);snapshot(out,b);snapshot(out,c);
            // Actual all-six-map physical cuts use both raw dirty inherited
            // words and actual primed live/WG data in the ordinary NBT path.
            coldHashes.add(cold(root,new ChunkPos(-33+row,(row&1)==0?-1:0),a1,candidate));
            if(sections==24||sections==67)coldHashes.add(cold(root,new ChunkPos(32+row,1),a2,candidate));
            if(log)System.out.println("native shared heightmaps: sections "+sections+", exact logical/raw cuts and cold document");
            row++;
        }
        return new Result(bytes.toByteArray(),List.copyOf(coldHashes));
    }
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void crossLayout(){
        var scalar=fresh(-16,2,false);var candidate=fresh(-16,2,true);
        check(scalar.matchesUniformGround(candidate)&&candidate.matchesUniformGround(scalar),"lazy stock map cross-layout equality");
        candidate.setHeightWords(MAPS[0],raw(32,0,false));
        check(scalar.matchesUniformGround(candidate)&&candidate.matchesUniformGround(scalar),"lazy zero/full zero equality");
        candidate.setHeightWords(MAPS[0],raw(32,0,true));
        check(!scalar.matchesUniformGround(candidate)&&!candidate.matchesUniformGround(scalar),"dirty padding equality ignored");
        scalar.setHeightWords(MAPS[0],raw(32,0,true));
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            scalar.setBlock(x,-8,z,IDS[1]);candidate.setBlock(x,-8,z,IDS[1]);
            if((x+z)%3==0){scalar.setBlock(x,-7,z,IDS[3]);candidate.setBlock(x,-7,z,IDS[3]);}
        }
        check(candidate.matchesUniformGround(scalar)&&scalar.matchesUniformGround(candidate),"owned/mixed layout differs");
        var a=scalar.copyUniformGround();var b=candidate.copyUniformGround();
        check(a.matchesUniformGround(b)&&b.matchesUniformGround(a),"shared/mixed layout differs");
        var sa=a.spawnTerrain();var sb=b.spawnTerrain();
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            check(sa.surface(x,z)==sb.surface(x,z),"shared surface snapshot differs");
            check(a.stockMapPixel(x,z,0,null).equals(b.stockMapPixel(x,z,0,null)),"shared scalar map pixel differs");
        }
        for(int z=0;z<16;z+=4)for(int x=0;x<16;x+=4)
            check(a.stockMapPixel(x,z,2,null).equals(b.stockMapPixel(x,z,2,null)),"shared wide map pixel differs");
        // Public array returned by serialization must never alias a sibling.
        long[] detached=b.heightWords(MAPS[1]);detached[0]^=1;
        check(Arrays.equals(a.heightWords(MAPS[1]),b.heightWords(MAPS[1])),"heightWords escaped immutable image");
    }
    private static void fallback(){
        var props=PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true)));
        var c=new WorldChunk(0,1,props,props.plainsBiome(),true);var copy=c.copyUniformGround();
        check(c.nativeHeightmapSlots()==6&&!c.sharesNativeHeightmaps(copy),"foreign properties admitted candidate");
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("native-shared-heightmaps");
        try{
            fallback();crossLayout();var scalar=run(dir.resolve("scalar"),false,false);var candidate=run(dir.resolve("candidate"),true,true);
            check(Arrays.equals(scalar.witness,candidate.witness),"scalar/candidate native map bytes differ at "+Arrays.mismatch(scalar.witness,candidate.witness));
            check(scalar.coldHashes.equals(candidate.coldHashes)&&candidate.coldHashes.size()==12,"physical FULL hashes differ");
            if(args.length==2&&args[0].equals("--emit"))Files.write(Path.of(args[1]),candidate.witness);
            if(args.length==2&&args[0].equals("--native")){
                byte[] nativeBytes=Files.readAllBytes(Path.of(args[1]));
                check(Arrays.equals(nativeBytes,candidate.witness),"native map output differs at "+Arrays.mismatch(nativeBytes,candidate.witness)+" lengths "+nativeBytes.length+"/"+candidate.witness.length);
            }
            check(candidate.witness.length==1204960&&SavedWorldWritePlan.digest(candidate.witness).equals(NATIVE_SHA),"pinned native heightmap witness changed");
            System.out.println("native shared heightmaps: "+candidate.witness.length+" exact bytes, 12 cold FULLs, SHA-256 "+SavedWorldWritePlan.digest(candidate.witness));
        }finally{try(var walk=Files.walk(dir)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
