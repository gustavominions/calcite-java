package calcite.world;

import calcite.data.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Explicit, instance-owned pack metadata used by detached structure placement. */
public final class StructureAssets {
    private static final int LIMIT=1024*1024;
    private static final String ARCHIVE_SHA="216f0bb8545af54ca8d950d7f5c25e674068b326492007ae2030ec2955e73fb1";
    private static final String PAYLOAD_SHA="46909c9ad2f3626583f1fa45951104f8664a0b07d9970cad6271d5784c95746a";
    private final Map<?,?> classes;
    private final Map<?,?> biomeTags, templateSizes;
    private Map<String,Object> setTags=Map.of();
    private StockStructureHolders stockHolders;
    private Set<String> stockProcessors=Set.of(),stockPlacedFeatures=Set.of();
    private volatile JigsawPools.SavedCampCatalog savedCampCatalog;
    private final List<StructurePlacements.Entry> sets;
    private final List<String> order;

    private StructureAssets(List<?> payload) {
        classes=SurfaceAssets.map(payload.get(1));
        biomeTags=SurfaceAssets.map(payload.get(2));
        templateSizes=SurfaceAssets.map(payload.get(3));
        order=classes.keySet().stream().map(StructureAssets::id).sorted(StructureAssets::order).toList();
        var biomeCache=new HashMap<String,Set<String>>();
        var setEntries=SurfaceAssets.map(payload.get(0)).entrySet().stream().sorted((a,b)->order(id(a.getKey()),id(b.getKey()))).toList();
        var result=new ArrayList<StructurePlacements.Entry>();
        for(var pair:setEntries) {
            String key=id(pair.getKey());
            var input=SurfaceAssets.map(pair.getValue());
            var members=new ArrayList<StructurePlacements.Member>();
            for(var item:ClimateRouter.list(input.get("structures"))) {
                var member=SurfaceAssets.map(item);
                String name=id(member.get("structure"));
                var allowed=biomeCache.computeIfAbsent(name,n->biomes(definition(n).get("biomes")));
                members.add(new StructurePlacements.Member(name,SurfaceAssets.i(member.get("weight")),allowed));
            }
            result.add(new StructurePlacements.Entry(key,readPlacement(input.get("placement")),List.copyOf(members)));
        }
        sets=List.copyOf(result);
    }

    public static StructureAssets open(Path local) throws IOException {
        if(!Files.isRegularFile(local)||Files.size(local)>LIMIT) throw new IOException("not a bounded generated structure asset");
        byte[] raw;
        try(var f=Files.newInputStream(local)) { raw=f.readNBytes(LIMIT+1); }
        if(raw.length>LIMIT||!ARCHIVE_SHA.equals(hash(raw))) throw new IOException("structure asset file SHA-256 mismatch");
        byte[] payload;
        try(var f=new GZIPInputStream(new ByteArrayInputStream(raw))) { payload=f.readNBytes(LIMIT+1); }
        if(payload.length>LIMIT||!PAYLOAD_SHA.equals(hash(payload))) throw new IOException("structure asset content SHA-256 mismatch");
        var decoded=ClimateRouter.list(JsonReader.parseFrame(new String(payload,StandardCharsets.US_ASCII)));
        if(decoded.size()!=4) throw new IOException("incorrect structure asset schema");
        return new StructureAssets(decoded);
    }

    /** Load the structure-set tags from the same pinned server bundle as the templates. */
    public static StructureAssets open(Path local,Path bundle) throws IOException {
        return open(local,VerifiedVanillaBundle.open(bundle));
    }

    public static StructureAssets open(Path local,VerifiedVanillaBundle bundle)throws IOException {
        var result=open(local);
        String prefix="data/minecraft/tags/worldgen/structure_set/";
        String structureTagPrefix="data/minecraft/tags/worldgen/structure/",
                structurePrefix="data/minecraft/worldgen/structure/";
        var tags=new HashMap<String,Object>();
        var structureTags=new HashMap<String,List<Object>>();
        var structureNames=new HashSet<String>();
        var processors=new HashSet<String>();var features=new HashSet<String>();
        final String processorPrefix="data/minecraft/worldgen/processor_list/",
                featurePrefix="data/minecraft/worldgen/placed_feature/";
        try(var zip=bundle.worldEntries()){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                String name=entry.getName();
                if(name.endsWith(".json")){
                    if(name.startsWith(processorPrefix))processors.add("minecraft:"+name.substring(processorPrefix.length(),name.length()-5));
                    if(name.startsWith(featurePrefix))features.add("minecraft:"+name.substring(featurePrefix.length(),name.length()-5));
                    if(name.startsWith(structurePrefix))structureNames.add("minecraft:"+name.substring(structurePrefix.length(),name.length()-5));
                }
                if(!name.endsWith(".json"))continue;
                if(name.startsWith(structureTagPrefix)){
                    byte[] raw=zip.readNBytes(LIMIT+1);
                    if(raw.length>LIMIT)throw new IOException("structure tag exceeds limit");
                    String tag="minecraft:"+name.substring(structureTagPrefix.length(),name.length()-5);
                    if(structureTags.putIfAbsent(tag,List.of(JsonReader.parseTreeFirstRootMembers(new String(raw,StandardCharsets.UTF_8))))!=null)
                        throw new IOException("duplicate verified structure tag");
                    continue;
                }
                if(!name.startsWith(prefix))continue;
                byte[] raw=zip.readNBytes((1<<20)+1);
                if(raw.length>1<<20)throw new IOException("structure-set tag exceeds limit");
                tags.put("minecraft:"+name.substring(prefix.length(),name.length()-5),
                        JsonReader.parseTree(new String(raw,StandardCharsets.UTF_8)));
            }
        }
        if(!structureNames.equals(Set.copyOf(result.order))||structureTags.isEmpty())
            throw new IOException("verified structure holder registry differs");
        result.stockHolders=new StockStructureHolders(structureNames,structureTags);
        result.setTags=Map.copyOf(tags);
        result.stockProcessors=Set.copyOf(processors);result.stockPlacedFeatures=Set.copyOf(features);
        return result;
    }

    /** Bind one detached projection of the actual verified stock pool
     * owner, not a second jar scan or a mutable generator. An asset-only
     * reader without the verified bundle remains unbound. */
    synchronized void bindSavedCampCatalog(JigsawPools pools){
        if(savedCampCatalog==null&&!stockProcessors.isEmpty()&&!stockPlacedFeatures.isEmpty()&&pools.completeStock())
            savedCampCatalog=pools.savedCampCatalog();
    }
    JigsawPools.SavedCampCatalog savedCampCatalog(){return savedCampCatalog;}
    boolean stockProcessor(String id){return stockProcessors.contains(id);}
    boolean stockPlacedFeature(String id){return stockPlacedFeatures.contains(id);}

    /** Available only from the same verified stock bundle as this structure
     * owner; asset-only fixture tables never invent a tag registry. */
    java.util.Optional<StockStructureHolders> stockHolders(){return java.util.Optional.ofNullable(stockHolders);}

    List<String> setTag(String name) {
        var out=new java.util.LinkedHashSet<String>();
        expandSetTag(name,out,new HashSet<>());
        return List.copyOf(out);
    }
    private void expandSetTag(String name,Set<String> out,Set<String> visiting) {
        if(!visiting.add(name))throw new IllegalArgumentException("cyclic structure-set tag");
        var doc=setTags.get(name);
        if(doc==null)throw new IllegalArgumentException("unknown structure-set tag");
        for(Object raw:ClimateRouter.list(SurfaceAssets.map(doc).get("values"))){
            String value=raw instanceof String s?s:SurfaceAssets.text(SurfaceAssets.map(raw).get("id"));
            if(value.startsWith("#"))expandSetTag(ClimateRouter.qualified(value.substring(1)),out,visiting);
            else out.add(ClimateRouter.qualified(value));
        }
        visiting.remove(name);
    }

    List<String> registryOrder() { return order; }
    List<StructurePlacements.Entry> sets() { return sets; }
    record TemplateSize(int x,int y,int z) {}
    boolean hasTemplate(String name) { return templateSizes.containsKey(name); }

    TemplateSize size(String name) {
        var row=ClimateRouter.list(templateSizes.get(name));
        return new TemplateSize(SurfaceAssets.i(row.get(0)),SurfaceAssets.i(row.get(1)),SurfaceAssets.i(row.get(2)));
    }

    Map<?,?> definition(String name) { return SurfaceAssets.map(classes.get(name)); }

    Set<String> biomes(Object value) {
        var result=new HashSet<String>();
        addBiomes(value,result,new HashSet<>(),0);
        return Set.copyOf(result);
    }

    private void addBiomes(Object value,Set<String> out,Set<String> active,int depth) {
        if(depth>64) throw new IllegalArgumentException("structure biome tag depth");
        if(value instanceof List<?> list) {
            for(var element:list) addBiomes(element,out,active,depth);
            return;
        }
        if(value instanceof Map<?,?> row) {
            String key=SurfaceAssets.text(row.get("id"));
            if(Boolean.FALSE.equals(row.get("required"))&&key.startsWith("#")&&!biomeTags.containsKey(id(key.substring(1)))) return;
            addBiomes(key,out,active,depth);
            return;
        }
        String name=SurfaceAssets.text(value);
        if(!name.startsWith("#")) { out.add(id(name)); return; }
        String key=id(name.substring(1));
        if(!active.add(key)) throw new IllegalArgumentException("cyclic structure biome tag");
        addBiomes(SurfaceAssets.map(biomeTags.get(key)).get("values"),out,active,depth+1);
        active.remove(key);
    }

    private StructurePlacements.Placement readPlacement(Object value) {
        var p=SurfaceAssets.map(value);
        String type=id(p.get("type"));
        if(type.equals("minecraft:dimension_origin")) return new StructurePlacements.Origin();
        var reducer=p.containsKey("frequency_reduction_method")?switch(SurfaceAssets.text(p.get("frequency_reduction_method"))) {
            case "legacy_type_1" -> StructurePlacements.Reducer.LEGACY_1;
            case "legacy_type_2" -> StructurePlacements.Reducer.LEGACY_2;
            case "legacy_type_3" -> StructurePlacements.Reducer.LEGACY_3;
            case "default" -> StructurePlacements.Reducer.DEFAULT;
            default -> throw new IllegalArgumentException("unknown structure frequency method");
        }:StructurePlacements.Reducer.DEFAULT;
        float frequency=p.containsKey("frequency")?(float)SurfaceAssets.number(p.get("frequency")):1f;
        int salt=SurfaceAssets.i(p.get("salt")), excess=0;
        String exclusion=null;
        if(p.containsKey("exclusion_zone")) {
            var rule=SurfaceAssets.map(p.get("exclusion_zone"));
            exclusion=id(rule.get("other_set"));
            excess=SurfaceAssets.i(rule.get("chunk_count"));
        }
        var core=new StructurePlacements.Common(reducer,frequency,salt,exclusion,excess);
        if(type.equals("minecraft:concentric_rings"))
            return new StructurePlacements.Concentric(core,SurfaceAssets.i(p.get("distance")),SurfaceAssets.i(p.get("spread")),
                    SurfaceAssets.i(p.get("count")),biomes(p.get("preferred_biomes")));
        if(!type.equals("minecraft:random_spread")) throw new IllegalArgumentException("unknown structure placement");
        return new StructurePlacements.RandomSpread(core,SurfaceAssets.i(p.get("spacing")),SurfaceAssets.i(p.get("separation")),
                "triangular".equals(p.get("spread_type")));
    }

    private static int order(String a,String b) {
        int na=a.indexOf(':'),nb=b.indexOf(':');
        int p=a.substring(na+1).compareTo(b.substring(nb+1));
        return p==0?a.substring(0,na).compareTo(b.substring(0,nb)):p;
    }
    private static String id(Object value) { return ClimateRouter.qualified(SurfaceAssets.text(value)); }
    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
