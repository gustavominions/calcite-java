package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.RetainedStockScatteredTest.*;
import static calcite.world.RetainedVillageGapsTest.*;

public final class RetainedMineshaftGapTest {
    private static final ChunkPos CENTER=new ChunkPos(-12,-32),START=new ChunkPos(-12,-29);
    private static final long OLD=20261110L,CURRENT=45;
    private static final String DIM="minecraft:overworld",BIOME="minecraft:jungle",MINE="minecraft:mineshaft";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final CompoundTag EMPTY_STRUCTURE=new CompoundTag(Map.of("starts",EMPTY,"References",EMPTY));

    private static byte[] resource(String name)throws IOException{
        try(var in=Objects.requireNonNull(RetainedMineshaftGapTest.class.getResourceAsStream(name))){return in.readAllBytes();}
    }
    private static void proveNative(byte[] nativePlacement,CompoundTag start,FreshWorldTerrain.StructureProof base)throws Exception{
        check(sha(nativePlacement).equals("40dc0231dfc3d1ed0437a1b06ad8c3abadd59fb806146a95b9951ff65e84d216"),"wrong native no-placement witness");
        var ref=ByteBuffer.wrap(nativePlacement).order(ByteOrder.LITTLE_ENDIAN);var out=new ByteArrayOutputStream();
        compareTag(ref,out,start,"actual native mineshaft");
        var refs=(CompoundTag)base.structures().children().get("References");
        compare(ref,out,refs.children().size(),"native references");
        compareTag(ref,out,new StringTag(MINE),"native registry id");
        long[] keys=((LongArrayTag)refs.children().get(MINE)).value();
        compare(ref,out,keys.length,"native ref count");compare(ref,out,(int)keys[0],"native saved x");compare(ref,out,(int)(keys[0]>>32),"native saved z");
        compare(ref,out,0,"native NONE adaptation");
        compare(ref,out,WorldgenRandom.xoroshiro(24L).nextInt(),"native unchanged placement RNG");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        compare(ref,out,required.size(),"native rank terrain closure");
        var outer=outerSlots(CENTER);compare(ref,out,outer.size(),"native exterior slots");
        for(var p:outer){compare(ref,out,p.x(),"native exterior x");compare(ref,out,p.z(),"native exterior z");}
        check(!ref.hasRemaining(),"trailing native no-placement source");
        check(out.size()==16918&&sha(out.toByteArray()).equals("d31c601d20f2a939ca239c6c6ef1929b91eac04cc4e4c588bcacb189c2ae4bc6"),"canonical native NONE witness");
        System.out.printf("actual native NONE mineshaft: %d canonical bytes sha256 %s, %d required terrain slots, %d exterior%n",
                out.size(),sha(out.toByteArray()),required.size(),outer.size());
    }

    private static NoiseTerrain.Chunk provePre(ChunkNbtDocument pre,byte[] nativeTerrain,SurfaceAssets surface,CarverAssets carver,ClimateBiomeSource source)throws Exception{
        check(sha(nativeTerrain).equals("823e27f54bac777ab3156a73b6e4df471d0dd9198e4500083b89c6bb2c6cf8ef"),"wrong native PRE terrain witness");
        var terrain=new CarverTerrain(surface,carver,DIM,CURRENT,source,null,null);
        var old=List.of(pre);var blender=new LegacyTerrainBlender.Region(old,LEVEL).at(CENTER);var filter=LegacyCarvingFilter.fromDocuments(CENTER,old);
        var cut=terrain.blendedRetrogen(CENTER.x(),CENTER.z(),LEVEL,ChunkRetrogen.read(pre,LEVEL),null,filter,blender,(x,y,z)->BIOME);
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){TerrainOracle.writeChunk(cut,out);}
        check(Arrays.equals(bytes.toByteArray(),nativeTerrain),"actual native blended PRE mismatch");
        return cut;
    }
    private static ChunkNbtDocument parked(ChunkNbtDocument pre,NoiseTerrain.Chunk exact)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();var sections=new ArrayList<Tag>();
        for(var sec:pre.sections()){
            var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)p.set(x,y,z,exact.state(x,(sec.y()<<4)+y,z));
            sections.add(sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,p).tag());
        }
        return markOldGapTerrain(with(pre,"sections",new ListTag(10,sections)));
    }
    private static void refuse(Path root,Path folder,SurfaceAssets surface,CarverAssets carver,Path facts,
                               StockWorldGeneration.Structures assets,ChunkNbtDocument stage,boolean bound)throws Exception{
        write(folder,stage);
        try(var owner=SavedWorldStart.open(root)){
            if(bound)owner.bindSavedStructureAssets(assets.assets());
            var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
            try{disk(owner,gen).readForTicket(stage.position(),new AtomicBoolean(true),gen,null);throw new AssertionError("unproved active NONE source admitted");}
            catch(IOException|UnsupportedOperationException expected){}
        }
        check(Arrays.equals(read(folder,stage.position()),stage.bytes()),"refused source changed");
    }

    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");
        if(args.length!=0&&args.length!=2)throw new IllegalArgumentException("optional freshly executed native placement and terrain files");
        Path dir=Path.of(env);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carver=CarverAssets.open(dir.resolve("carvers.json.gz"));var facts=dir.resolve("features.gz");
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",BIOME));
        var old=FreshWorldTerrain.withStructures(DIM,OLD,LEVEL,source,surface,carver,assets.assets(),assets.pools());
        var fresh=FreshWorldTerrain.withStructures(DIM,CURRENT,LEVEL,source,surface,carver,assets.assets(),assets.pools());
        check(LegacyProtoCompletion.initialStockSpawnEmpty(CURRENT,CENTER)&&!fresh.freshRetrogenAddsBelowZeroStart(CENTER),"actual current seed guards");
        check(!LegacyProtoCompletion.initialStockSpawnEmpty(43,CENTER),"positive initial spawn refusal source");
        byte[] preBytes=resource("native-none-gap-pre.nbt");
        check(sha(preBytes).equals("ee077ff8805e1a24e667da38a081a1974563d033c29f3819efcb3c13eea48109"),"changed physical PRE input");
        var pre=ChunkNbtDocument.read(preBytes);
        var exact=provePre(pre,args.length==2?Files.readAllBytes(Path.of(args[1])):resource("native-none-gap-terrain.bin"),surface,carver,source);
        Path root=Files.createTempDirectory("active-none-mineshaft-gap");
        try{
            SavedWorldStartTest.setUp(root);settings(root,OLD,BIOME);
            Path folder=root.resolve("dimensions/minecraft/overworld/region");
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));}
            var raw=(CompoundTag)old.savedStarts(START).children().get(MINE);
            var numbered=new LinkedHashMap<>(raw.children());numbered.put("references",new IntTag(7));
            var start=new CompoundTag(numbered);
            check(SavedTemplateStarts.exactStockMineshaftStart(MINE,START,start,geom).isPresent(),"native exact old mineshaft loader");
            var starts=new CompoundTag(Map.of(MINE,start));
            var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(CENTER,8))physicalStarts.put(p,p.equals(START)?starts:EMPTY);
            var retained=fresh.retainedMineshaftGapView(CENTER,physicalStarts,geom,assets.templates(),FeatureFacts.open(facts));
            var base=retained.proof();var certified=retained.world().certifyActiveGap(CENTER,base);
            check(((ListTag)start.children().get("Children")).elements().size()==151&&certified.activeGap()&&certified.gapKind()==FreshWorldTerrain.GapKind.MINESHAFT_NONE
                    &&!base.activeGap()&&!base.adapted()&&base.structures().equals(pre.tag().children().get("structures")),"explicit native NONE gap authority");
            proveNative(args.length==2?Files.readAllBytes(Path.of(args[0])):resource("native-none-gap-placement.bin"),start,base);
            var terminal=fresh.retainedSavedJigsawView(CENTER,physicalStarts,geom,assets.templates(),FeatureFacts.open(facts),true);
            try{terminal.world().certifyActiveGap(CENTER,terminal.proof());throw new AssertionError("terminal-only old loader granted active NONE authority");}
            catch(UnsupportedOperationException expected){}
            // A real neighboring center intersecting this very same loaded
            // mineshaft must not convert its NONE terminal proof to an
            // active no-placement authority. Keep the actual old box.
            ChunkPos crossing=null;
            outer:for(var row:((ListTag)start.children().get("Children")).elements()){
                int[] box=((IntArrayTag)((CompoundTag)row).children().get("BB")).value();
                for(int z=box[2]>>4;z<=box[5]>>4;z++)for(int x=box[0]>>4;x<=box[3]>>4;x++){
                    var q=new ChunkPos(x,z);
                    if(!q.equals(START)&&Math.max(Math.abs(x-START.x()),Math.abs(z-START.z()))<=8
                            &&LegacyProtoCompletion.initialStockSpawnEmpty(CURRENT,q)){crossing=q;break outer;}
                }
            }
            check(crossing!=null,"no actual intersecting old mineshaft control");
            var crossed=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(crossing,8))crossed.put(p,p.equals(START)?starts:EMPTY);
            var intersection=fresh.retainedMineshaftGapView(crossing,crossed,geom,assets.templates(),FeatureFacts.open(facts));
            try{intersection.world().certifyActiveGap(crossing,intersection.proof());throw new AssertionError("intersecting old mine admitted");}
            catch(UnsupportedOperationException expected){}
            // Native center PRE is a physical named NBT fixture consumed by the
            // separate native terrain witness. Parked uses that matched terrain.
            var ownerStruct=new CompoundTag(Map.of("starts",starts,"References",new CompoundTag(Map.of(MINE,new LongArrayTag(new long[]{START.pack()})))));
            var ownerDoc=oldGapSource(START,false,BIOME,ownerStruct);
            settings(root,CURRENT,BIOME);
            var fullNeighbor=outerFullTemplate(CENTER,BIOME);var positions=allPhysical(CENTER);
            for(boolean parked:new boolean[]{false,true}){
                var original=parked?parked(pre,exact):pre;
                check(parked?LegacyProtoCompletion.structuredGapTerrainSource(original,-64,24):LegacyProtoCompletion.structuredGapPreTerrainSource(original,-64,24),"exact physical NONE stage");
                var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
                for(var p:positions){
                    var doc=p.equals(CENTER)?original:p.equals(START)?with(at(fullNeighbor,p),"structures",ownerStruct):at(fullNeighbor,p);
                    write(folder,doc);
                    controls.add(with(p.equals(CENTER)?doc:controlQuarts(doc),"structures",EMPTY_STRUCTURE));
                    if(!p.equals(CENTER))halo.put(p,doc.bytes());
                }
                if(!parked){
                    refuse(root,folder,surface,carver,facts,assets,original,false);
                    try(var holder=SavedWorldStart.open(root)){
                        holder.bindSavedStructureAssets(assets.assets());var gen=holder.stockGeneration(DIM,surface,carver,facts,assets);
                        try{gen.resumePositiveStructureBorder(original,List.of(),BOUNDS,geom);throw new AssertionError("unproved level-34 NONE border admitted");}
                        catch(UnsupportedOperationException expected){}
                    }
                    var invalid=with(original,"structures",new CompoundTag(Map.of("starts",EMPTY,"References",new CompoundTag(Map.of(MINE,new LongArrayTag(new long[]{START.pack(),CENTER.pack()}))))));
                    refuse(root,folder,surface,carver,facts,assets,invalid,true);
                    var missing=new ChunkPos(CENTER.x()+1,CENTER.z());
                    try(var file=AnvilRegionFile.open(folder,missing.regionX(),missing.regionZ(),true)){file.clear(missing,71);}
                    refuse(root,folder,surface,carver,facts,assets,original,true);
                    write(folder,ChunkNbtDocument.read(halo.get(missing)));
                    write(folder,original);
                    settings(root,43,BIOME);
                    // Even though the old marked FULL target did not need
                    // an initial spawn on native, the newly admitted NONE
                    // comparison is fenced to our exact negative cohort.
                    refuse(root,folder,surface,carver,facts,assets,original,true);
                    settings(root,CURRENT,BIOME);
                }
                byte[] expectedBytes,packet;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var resume=(TicketedStockChunks.SavedRead.Resume)disk(owner,gen).readForTicket(CENTER,new AtomicBoolean(true),gen,null);
                    var columns=drainGap(CENTER,resume);
                    if(parked){
                        var body=columns.get(CENTER);var reg=VanillaWorldRegistries.v26_4_1();
                        check(body.terrain().column().block(8,-36,8)==SurfaceAssets.state("minecraft:gold_block"),"parked native NONE terrain reran");
                        var quarts=SavedTerrainColumns.quarts(original,LEVEL);
                        for(int i=0;i<24;i++){
                            var palette=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),body.terrain().noiseBiomes().get(i));
                            for(int q=0;q<64;q++)check(palette.get(q)==quarts.get(i).get(q),"parked native NONE quarts changed");
                        }
                        var ticks=SavedChunkTicks.WORLDGEN.read(CENTER,original.tag());
                        check(body.ticks().blocks().containsAll(ticks.blocks())&&body.ticks().fluids().containsAll(ticks.fluids())
                                &&body.terrain().postProcessing().get(1).contains(2<<8|4<<4|3),"parked native NONE marks/ticks lost");
                    }
                    var result=resume.finish().save(columns).orElseThrow();
                    var control=controls.stream().filter(d->d.position().equals(CENTER)).findFirst().orElseThrow();
                    var independent=parked?FreshStockDecoration.open(CENTER,DIM,CURRENT,LEVEL,source,surface,carver,facts,null,false,controls):
                            FreshStockDecoration.strictLegacyBorder(CENTER,DIM,CURRENT,LEVEL,source,surface,carver,facts,controls);
                    while(independent.advance()){}
                    var expected=nativeOrderedFullSections(with(LegacyProtoCompletion.merge(control,
                            FreshStockLighting.finish(CENTER,independent.take().orElseThrow(),true,TICKS,0),BOUNDS),"structures",base.structures()));
                    expectedBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                    check(Arrays.equals(result.document().bytes(),expectedBytes)&&Arrays.equals(result.packet().encode(),packet)
                            &&Arrays.equals(read(folder,CENTER),expectedBytes),"actual NONE gap independent terrain/light mismatch");
                    var before=SavedTerrainColumns.blocks(original,LEVEL);var after=SavedTerrainColumns.blocks(result.document(),LEVEL);
                    for(int i=64*256;i<before.length;i++)check(before[i]==after[i],"old above-zero blocks changed");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var result=disk(owner,gen).load(CENTER).orElseThrow();
                    check(Arrays.equals(result.document().bytes(),expectedBytes)&&Arrays.equals(result.packet().encode(),packet),"cold native NONE source mismatch");
                }
                for(var entry:halo.entrySet())check(Arrays.equals(read(folder,entry.getKey()),entry.getValue()),"NONE gap changed physical neighbor");
                System.out.printf("actual mineshaft NONE %s: FULL %d packet %d, %d unchanged physical slots%n",
                        parked?"TERRAIN":"PRE",expectedBytes.length,packet.length,halo.size());
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
