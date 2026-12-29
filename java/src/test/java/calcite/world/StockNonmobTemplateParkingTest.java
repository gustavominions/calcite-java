package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/** Actual verified non-mob jigsaw anchors and native parked identities. */
public final class StockNonmobTemplateParkingTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);

    private static FeatureRegion region(FeatureFacts facts,int cx,int cz){
        var fill=new NoiseTerrain.Chunk(LEVEL,new int[16384],new int[256],new int[256],
                java.util.Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,47,(x,y,z)->"minecraft:plains",null,63,64,false);
    }
    private static List<String> inventory(VerifiedVanillaBundle bundle,StockStructureTemplates catalog)throws Exception{
        String prefix="data/minecraft/structure/";
        var names=new ArrayList<String>();
        try(var zip=bundle.worldEntries()){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String path=e.getName();
                if(!path.startsWith(prefix)||!path.endsWith(".nbt"))continue;
                String name=path.substring(prefix.length(),path.length()-4);
                if(!name.startsWith("abandoned_camp/camp/")&&!name.equals("village/taiga/houses/taiga_armorer_2"))continue;
                name="minecraft:"+name;
                var t=catalog.template(name);
                if(!t.entityAnchors().isEmpty()&&t.entityAnchors().stream().allMatch(a->
                        a.data().children().get("id") instanceof StringTag id
                                &&(id.value().equals("minecraft:cushion")||id.value().equals("minecraft:armor_stand"))))
                    names.add(name);
            }
        }
        names.sort(String::compareTo);
        return List.copyOf(names);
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
        return "native order";
    }
    private static byte[] emit(ByteArrayOutputStream out,ListTag list,ByteBuffer reference,String label)throws Exception{
        byte[] body=NbtCodec.writeNetwork(list);
        if(reference!=null){
            byte[] expected=new byte[reference.getInt()];reference.get(expected);
            var decoded=(ListTag)NbtCodec.readNetwork(expected);
            if(!decoded.equals(list))throw new AssertionError(label+" semantic "+diff(decoded,list));
            if(!Arrays.equals(expected,body))throw new AssertionError(label+" NBT order differs at "+Arrays.mismatch(expected,body));
        }
        word(out,body.length);out.write(body);return body;
    }
    private static void fence(FeatureFacts facts,StockStructureTemplates templates){
        var r=region(facts,0,0);
        var camel=templates.template("minecraft:village/desert/camel_spawn").entityAnchors().getFirst();
        StockTemplateEntities.place(camel,r,8,16,8,0,true);
        var first=(CompoundTag)r.chunk(0,0).entities.getFirst();
        var other=templates.template("minecraft:abandoned_camp/camp/bamboo_jungle/campsite_bamboo_jungle_1");
        for(var anchor:other.entityAnchors())StockTemplateEntities.place(anchor,r,4,16,4,0,true);
        var rows=FeatureRegion.entityTags(new ChunkPos(0,0),r.chunk(0,0));
        check(rows.size()==3&&rows.getFirst().equals(first),"seeded mob changed at parked handoff");
        for(int i=1;i<rows.size();i++){
            check(rows.get(i).children().get("UUID").equals(ParkedEntityUuids.at(new ChunkPos(0,0),i)),"mixed ordinal identity");
            check(!((CompoundTag)r.chunk(0,0).entities.get(i)).children().containsKey("UUID"),"raw template unexpectedly named");
        }
        var rawUnknown=new CompoundTag(Map.of("id",new StringTag("minecraft:cushion"),"Pos",
                new ListTag(6,List.of(new DoubleTag(1),new DoubleTag(16),new DoubleTag(1)))));
        r.addEntity(new FeatureRegion.Pos(1,16,1),rawUnknown);
        check(FeatureRegion.entityTags(new ChunkPos(0,0),r.chunk(0,0)).getLast().equals(rawUnknown),
                "unmarked row was assigned a template identity");
        var imposter=region(facts,0,0).withStrictImposterWrites();
        imposter.chunk(0,0).imposter=true;
        try{
            StockTemplateEntities.place(other.entityAnchors().getFirst(),imposter,4,16,4,0,true);
            throw new AssertionError("imposter admitted stock template entity");
        }catch(UnsupportedOperationException expected){}
        check(imposter.chunk(0,0).entities.isEmpty(),"imposter refusal wrote template row");
        var rejected=region(facts,0,0).withSharedReadOnly();
        try{
            StockTemplateEntities.place(other.entityAnchors().getFirst(),rejected,4,16,4,0,true);
            throw new AssertionError("shared owner admitted template entity");
        }catch(FeatureRegion.SharedWriteRequired expected){}
        check(rejected.chunk(0,0).entities.isEmpty(),"shared refusal wrote template entity");
        for(var bad:List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:cow"))),
                new CompoundTag(Map.of("id",new StringTag("minecraft:cushion"),"UUID",ParkedEntityUuids.at(new ChunkPos(0,0),0))))){
            try{r.addParkedStockTemplateEntity(new FeatureRegion.Pos(0,16,0),bad);throw new AssertionError("invalid parked row admitted");}
            catch(IllegalArgumentException expected){}
        }
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundlePath=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundlePath==null)StandaloneSkip.missing("stock feature facts and verified jigsaw bundle");
        var facts=FeatureFacts.open(Path.of(ff));
        var bundle=VerifiedVanillaBundle.open(Path.of(bundlePath));
        var templates=StockStructureTemplates.open(bundle);
        var names=inventory(bundle,templates);
        int anchors=names.stream().mapToInt(n->templates.template(n).entityAnchors().size()).sum();
        ByteBuffer reference=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        word(out,names.size());word(out,anchors);
        if(reference!=null){check(reference.getInt()==names.size(),"native names count");check(reference.getInt()==anchors,"native anchor count");}
        for(String name:names){
            byte[] bytes=name.getBytes(StandardCharsets.UTF_8);word(out,bytes.length);out.write(bytes);
            if(reference!=null){byte[] nativeName=new byte[reference.getInt()];reference.get(nativeName);check(Arrays.equals(bytes,nativeName),"native template names");}
        }
        int cases=0,entities=0,lists=0,physical=0;
        var scratch=Files.createTempDirectory("stock-template-parking");
        try{
            for(int[] center:new int[][]{{0,0},{-17,3},{19,-33}})for(int turn=0;turn<4;turn++){
                int cx=center[0],cz=center[1],baseX=cx<<4,baseZ=cz<<4;
                var r=region(facts,cx,cz);
                var placement=new StructureTemplatePlacement(templates,facts,r,cx,cz);
                var placer=WorldgenRandom.xoroshiro(27);
                for(String name:names){
                    var t=templates.template(name);
                    int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE;
                    for(var entity:t.entityAnchors()){
                        int[] v=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
                        minX=Math.min(minX,v[0]);minZ=Math.min(minZ,v[1]);
                    }
                    int x=baseX+2-minX,z=baseZ+2-minZ;
                    var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
                            "projection",new StringTag("rigid"),"location",new StringTag(name),"processors",new StringTag("minecraft:empty")));
                    var piece=new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(baseX,1,baseZ,baseX+15,63,baseZ+15),
                            -1,0,Map.of("PosX",new IntTag(x),"PosY",new IntTag(16),"PosZ",new IntTag(z),
                            "rotation",new StringTag(List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90").get(turn)),
                            "pool_element",element));
                    placement.place(piece,placer,new FeatureRegion.Pos(x,16,z));
                    word(out,1);if(reference!=null)check(reference.getInt()==1,"native placement");
                }
                int rng=r.regionRandom().nextInt();word(out,rng);
                if(reference!=null)check(reference.getInt()==rng,"native region RNG");
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var pos=new ChunkPos(cx+dx,cz+dz);
                    var c=r.chunk(pos.x()<<4,pos.z()<<4);
                    var raw=new ListTag(c.entities.isEmpty()?0:10,List.copyOf(c.entities));
                    String label=pos+"/"+turn;
                    emit(out,raw,reference,label+" raw");lists++;
                    var parked=FeatureRegion.entityTags(pos,c);
                    entities+=parked.size();
                    var saved=new ListTag(parked.isEmpty()?0:10,new ArrayList<Tag>(parked));
                    emit(out,saved,reference,label+" parked");lists++;
                    if(parked.isEmpty())continue;
                    byte[] bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(pos,parked)));
                    try(var mca=AnvilRegionFile.open(scratch,pos.regionX(),pos.regionZ(),false)){
                        mca.write(pos,bytes,AnvilCompression.DEFLATE,123);
                    }
                    try(var mca=AnvilRegionFile.open(scratch,pos.regionX(),pos.regionZ(),false)){
                        byte[] cold=mca.read(pos).orElseThrow();
                        check(Arrays.equals(cold,bytes),"cold parked sidecar bytes");
                        var named=NbtCodec.readNamed(cold,NbtCodec.DEFAULT_LIMITS);
                        check(EntityChunkData.readCurrent(pos,(CompoundTag)named.tag()).entities().equals(parked),"cold parked entities");
                    }
                    word(disk,bytes.length);disk.write(bytes);physical++;
                }
                cases++;
            }
            if(reference!=null)check(!reference.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        fence(facts,templates);
        byte[] transcript=out.toByteArray(),cold=disk.toByteArray();
        String digest=hash(transcript),coldDigest=hash(cold);
        check(names.size()==118&&anchors==226&&cases==12&&entities==2712&&lists==216&&transcript.length==1504131
                &&digest.equals("31fe7221d1ae94917fc8da5c03858b5150e80717b83f84d3d6932bd344bac9ef"),
                "native non-mob template transcript changed");
        check(physical==12&&cold.length==781416&&coldDigest.equals(
                "dbd2f3c1d6022f9c5e0331fa48b11e19a6710563112f130d2e5b1871d0f53e38"),"cold parked sidecars changed");
        System.out.printf("%d templates, %d anchors, %d cases, %d placed rows, %d lists, %d bytes sha256 %s; %d physical sidecars %d bytes sha256 %s%n",
                names.size(),anchors,cases,entities,lists,transcript.length,digest,physical,cold.length,coldDigest);
    }
}
