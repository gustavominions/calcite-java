package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ArrayList;
import java.util.stream.IntStream;

/** All ten stock abandoned village anchor palettes, actual native mob finalization and cold sidecars. */
public final class StockVillageZombieAnchorsTest {
    private static final List<String> NAMES=List.of("desert","plains","savanna","snowy","taiga").stream()
            .flatMap(biome->List.of("nitwit","unemployed").stream()
                    .map(kind->"minecraft:village/"+biome+"/zombie/villagers/"+kind)).toList();
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final int STONE=SurfaceAssets.state("minecraft:stone");
    private static FeatureRegion region(FeatureFacts facts,long seed,int cx,int cz){
        int[] states=new int[16384],heights=new int[256];
        Arrays.fill(states,STONE);Arrays.fill(heights,64);
        var fill=new NoiseTerrain.Chunk(LEVEL,states,heights,heights,java.util.Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->"minecraft:plains",null,63,64,false);
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static String hash(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static String diff(ListTag a,ListTag b){
        if(a.elements().size()!=b.elements().size())return "entity count "+a.elements().size()+"/"+b.elements().size();
        for(int i=0;i<a.elements().size();i++){
            var x=(CompoundTag)a.elements().get(i);var y=(CompoundTag)b.elements().get(i);
            if(x.equals(y))continue;
            var keys=new java.util.TreeSet<>(x.children().keySet());keys.addAll(y.children().keySet());
            var d=new ArrayList<String>();
            for(String key:keys)if(!Objects.equals(x.children().get(key),y.children().get(key))){
                Tag want=x.children().get(key),got=y.children().get(key);
                if(want instanceof IntArrayTag ai&&got instanceof IntArrayTag bi)d.add(key+" "+Arrays.toString(ai.value())+" / "+Arrays.toString(bi.value()));
                else d.add(key+" "+want+" / "+got);
            }
            return x.children().get("id")+" "+d;
        }
        return "unknown";
    }
    private static byte[] coldTerrain(FeatureRegion r,ChunkPos pos,long seed,Path folder)throws Exception{
        var all=new java.util.HashMap<ChunkPos,FreshStockDecoration.Column>();
        var registry=VanillaWorldRegistries.v26_4_1();
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,ChunkProperties.vanilla26_4_1().biomeCount(),
                registry.biomes().decode(new StringTag("minecraft:plains")));
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new java.util.HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,java.util.Collections.nCopies(4,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,seed,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),
                    new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(pos,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        byte[] bytes=saved.bytes();
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(SavedChunkTicks.WORLDGEN.read(pos,doc.tag()).equals(all.get(pos).ticks()),"cold scheduled ticks");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,4,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold authored anchor geometry");
        }
        return bytes;
    }
    private static void fence(FeatureFacts facts,StockStructureTemplates templates){
        var r=region(facts,13,0,0);
        var control=region(facts,13,0,0);
        var at=new FeatureRegion.Pos(4,16,4);
        String name=NAMES.getFirst();
        var source=templates.template(name).entityAnchors().getFirst().data().children();
        var changed=new java.util.HashMap<>(source);
        changed.put("equipment",new CompoundTag(Map.of("mainhand",new CompoundTag(Map.of()))));
        check(!StockStructureMobs.placeVillageZombie(r,at,"minecraft:zombie_villager",changed,4,16,4,0,0,name),
                "foreign equipment admitted");
        check(!StockStructureMobs.placeVillageZombie(r,at,"minecraft:zombie_villager",source,
                4,16,4,0,0,"minecraft:igloo/bottom"),"foreign template admitted");
        check(!StockStructureMobs.placeVillageZombie(r,at,"minecraft:zombie_villager",source,
                4,16,4,0,0,NAMES.get(1)),"foreign profession admitted");
        check(r.chunk(0,0).entities.isEmpty()&&r.regionRandom().nextInt()==control.regionRandom().nextInt(),
                "refused stock lane consumed an entity or RNG");
        // First genuine anchor on this seed requires the unsupported new
        // chicken mount; never turn it into an admitted unmounted zombie.
        var mount=region(facts,245,0,0);
        boolean refused=false;
        try{
            StockStructureMobs.placeVillageZombie(mount,at,"minecraft:zombie_villager",source,4,16,4,0,0,name);
        }catch(UnsupportedOperationException e){
            refused=e.getMessage().equals("stock village zombie requires native mount owner");
        }
        check(refused&&mount.chunk(0,0).entities.isEmpty(),"new mount must not publish an unmounted entity");
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified server jar");
        var facts=FeatureFacts.open(Path.of(ff));
        var templates=StockStructureTemplates.open(Path.of(bundle));
        fence(facts,templates);
        ByteBuffer nativeBytes=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();var terrain=new ByteArrayOutputStream();
        int cases=0,entities=0,physical=0,raw=0,binary=0,states=0,babies=0,left=0,armed=0;
        var temp=Files.createTempDirectory("stock-village-zombies");
        try{
            var terrainFolder=temp.resolve("region");var entitiesFolder=temp.resolve("entities");
            Files.createDirectories(terrainFolder);Files.createDirectories(entitiesFolder);
            for(long[] setup:new long[][]{{1,0,0},{47,-17,3},{93017,19,-33},{83,-1,-1},{551,4,-9},
                    {414,-6,2},{639,9,14},{6841,-34,-65}})for(int turn=0;turn<4;turn++){
                long seed=setup[0];int cx=(int)setup[1],cz=(int)setup[2],ox=cx<<4,oz=cz<<4;
                var r=region(facts,seed,cx,cz);
                var placement=new StructureTemplatePlacement(templates,facts,r,cx,cz);
                var placer=WorldgenRandom.xoroshiro(27);
                for(int i=0;i<NAMES.size();i++){
                    String name=NAMES.get(i);
                    var t=templates.template(name);
                    check(t.entityAnchors().size()==1&&t.palettes().getFirst().size()==3,"stock anchor palette changed");
                    var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
                            "projection",new StringTag("rigid"),"location",new StringTag(name),
                            "processors",new StringTag("minecraft:empty")));
                    String rotation=List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90").get(turn);
                    int x=ox+2+i%5*2,z=oz+3+i/5*4;
                    var piece=new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(x,16,z,x,18,z),
                            -1,0,Map.of("PosX",new IntTag(x),"PosY",new IntTag(16),"PosZ",new IntTag(z),
                            "rotation",new StringTag(rotation),"pool_element",element));
                    placement.place(piece,placer,new FeatureRegion.Pos(x,16,z));
                    word(out,1);
                    if(nativeBytes!=null)check(nativeBytes.getInt()==1,"native placement failed");
                }
                int next=r.regionRandom().nextInt(),pieceNext=placer.nextInt();
                word(out,next);word(out,pieceNext);
                String where=seed+"/"+cx+","+cz+"/"+turn;
                if(nativeBytes!=null){
                    int expected=nativeBytes.getInt();check(expected==next,where+" next region RNG "+expected+" / "+next);
                    check(nativeBytes.getInt()==pieceNext,where+" next piece RNG");
                }
                var center=r.chunk(ox,oz);int changed=0;
                for(int state:center.blocks){
                    if(state!=STONE){check(state==FeatureRegion.AIR,"unexpected placed state");changed++;}
                    word(out,state);if(nativeBytes!=null)check(nativeBytes.getInt()==state,where+" geometry");
                    states++;
                }
                check(changed==20&&center.blockEntities.isEmpty(),where+" whole jigsaw palette");
                byte[] savedTerrain=coldTerrain(r,new ChunkPos(cx,cz),seed,terrainFolder);
                word(terrain,savedTerrain.length);terrain.write(savedTerrain);
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var cp=new ChunkPos(cx+dx,cz+dz);var c=r.chunk(cp.x()<<4,cp.z()<<4);
                    var tags=FeatureRegion.entityTags(cp,c);entities+=tags.size();
                    check(tags.size()==(dx==0&&dz==0?10:0),where+" destination");
                    for(var tag:tags){
                        if(new ByteTag((byte)1).equals(tag.children().get("IsBaby")))babies++;
                        if(new ByteTag((byte)1).equals(tag.children().get("LeftHanded")))left++;
                        if(tag.children().containsKey("equipment"))armed++;
                    }
                    var list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                    byte[] body=NbtCodec.writeNetwork(list);
                    if(nativeBytes!=null){
                        byte[] reference=new byte[nativeBytes.getInt()];nativeBytes.get(reference);
                        var expected=(ListTag)NbtCodec.readNetwork(reference);
                        check(expected.equals(list),where+" chunk "+cp+" "+diff(expected,list));
                        check(Arrays.equals(reference,body),where+" chunk "+cp+" native NBT byte order");
                        binary++;
                    }
                    word(out,body.length);out.write(body);raw++;
                    if(tags.isEmpty())continue;
                    byte[] bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(cp,tags)));
                    int rx=Math.floorDiv(cp.x(),32),rz=Math.floorDiv(cp.z(),32);
                    try(var mca=AnvilRegionFile.open(entitiesFolder,rx,rz,false)){mca.write(cp,bytes,AnvilCompression.DEFLATE,123);}
                    try(var mca=AnvilRegionFile.open(entitiesFolder,rx,rz,false)){
                        byte[] saved=mca.read(cp).orElseThrow();check(Arrays.equals(saved,bytes),"cold sidecar bytes differ");
                        var named=NbtCodec.readNamed(saved,NbtCodec.DEFAULT_LIMITS);
                        check(EntityChunkData.readCurrent(cp,(CompoundTag)named.tag()).entities().equals(tags),"cold entities differ");
                    }
                    word(disk,bytes.length);disk.write(bytes);physical++;
                }
                cases++;
            }
            if(nativeBytes!=null)check(!nativeBytes.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        byte[] bytes=out.toByteArray(),sidecar=disk.toByteArray();
        String transcript=hash(bytes),cold=hash(sidecar);
        check(cases==32&&entities==320&&raw==288&&states==524288&&physical==32
                &&babies==20&&left==28&&armed==4&&bytes.length==2433856&&transcript.equals(
                "7c01ed3b01b14f4fe7994830eadf5b29cb1cbb85d3a21bd35c21c12c56a5ecf3"),
                "complete native stock family transcript changed");
        check(sidecar.length==334368&&cold.equals(
                "2e71719786fdf774ac80d0e390a7e925f96040dab80814d88df56a16d82575b7"),"cold entity sidecars changed");
        check(terrain.size()==193888&&hash(terrain.toByteArray()).equals(
                "80056396155e181fe251a7d9f1c5b14b22cf20aac34ca94a72af33ab18906708"),"cold FULL terrain changed");
        System.out.printf("%d cases, %d entities, %d states, %d babies, %d left, %d armed; %d lists (%d raw native matches), %d bytes %s; %d cold sidecars %d bytes sha256 %s%n",
                cases,entities,states,babies,left,armed,raw,binary,bytes.length,transcript,physical,sidecar.length,cold);
        System.out.printf("%d cold FULL terrain records, %d bytes sha256 %s%n",cases,terrain.size(),hash(terrain.toByteArray()));
    }
}
