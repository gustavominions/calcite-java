package calcite.pack;

import calcite.registry.RegistryTags;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Named stock world-registry freeze, separate from numeric synchronized
 * registries. This proves only retained stock holder existence. It neither
 * admits new worldgen IDs nor interprets custom generator definitions. */
final class StockWorldgenHolders {
    private static final List<String> GROUPS=List.of("worldgen/carver","worldgen/placed_feature","worldgen/structure");
    private static final List<String> OWNERS=List.of("worldgen/biome","cat_variant");
    private static final String MINECRAFT="minecraft:";
    private static final class Facts { static final Catalog STOCK=load(); }
    private record Source(String owner,String name,String target,List<String> refs) {}
    private record Group(List<PackResourceStacks.Id> names,PackResourceStacks.Pack<byte[]> stockTags,
                         Set<PackResourceStacks.Id> tagNames) {}
    private record Catalog(Map<String,Group> groups,List<Source> refs) {}
    private record Effective(Set<PackResourceStacks.Id> present,Set<PackResourceStacks.Id> tags,
                             Set<PackResourceStacks.Id> missing,boolean changed) {}

    static void validate(ServerDataPacks packs,PinnedVanillaRegistrySnapshot base,
                         Map<String,? extends Map<String,?>> replaced,List<SavedDimensions.Reference> selected)throws IOException{
        var relevant=selected.stream().filter(ref->GROUPS.contains(ref.registry())).toList();
        var stock=Facts.STOCK;
        var effective=new LinkedHashMap<String,Effective>();
        for(String group:GROUPS)effective.put(group,effective(packs,group,stock.groups.get(group)));
        boolean changed=effective.values().stream().anyMatch(Effective::changed);
        if(!changed&&relevant.isEmpty())return;
        if(!base.verifiedExport())throw new IOException("named stock worldgen holders require a verified registry base");
        var missingValues=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        var missingTags=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        for(String group:GROUPS)missingValues.put(group,new TreeSet<>(effective.get(group).missing));
        for(var ref:relevant)require(packs,ref.registry(),ref.id(),ref.tag(),effective,missingValues,missingTags);
        if(changed){
            // The compact table identifies stock entries still carrying original
            // provenance. Identical network NBT cannot prove a full worldgen
            // source, because native omits these holders from its packets.
            var retained=new HashMap<String,Set<String>>();
            for(String owner:OWNERS){
                boolean affected=owner.equals("worldgen/biome")
                        ? effective.get("worldgen/carver").changed||effective.get("worldgen/placed_feature").changed
                        : effective.get("worldgen/structure").changed;
                if(!affected)continue;
                String registry=MINECRAFT+owner;
                var unchanged=base.retainedStockEntryNames(registry);
                var selectedNames=replaced.get(registry);
                for(String name:base.entryNames(registry))
                    if(!unchanged.contains(name)&&(selectedNames==null||!selectedNames.containsKey(name)))
                        throw new IOException("unverified retained worldgen holder source: "+registry+" / "+name);
                retained.put(owner,unchanged);
            }
            for(Source source:stock.refs){
                if(!effective.get(source.target).changed||!retained.get(source.owner).contains(source.name))continue;
                var replacement=replaced.get(MINECRAFT+source.owner);
                if(replacement!=null&&replacement.containsKey(source.name))continue; // selected codec owns this row
                for(String ref:source.refs){
                    boolean tag=ref.startsWith("#");
                    require(packs,source.target,tag?ref.substring(1):ref,tag,effective,missingValues,missingTags);
                }
            }
        }
        for(String group:GROUPS){
            var values=missingValues.get(group);var tags=missingTags.get(group);
            if(!values.isEmpty())throw unbound(group,"values",values);
            if(tags!=null&&!tags.isEmpty())throw unbound(group,"tags",tags);
        }
    }

    private static Effective effective(ServerDataPacks packs,String group,Group stock)throws IOException{
        var present=new ArrayList<PackResourceStacks.Id>();boolean changed=false;
        for(var id:stock.names){
            if(packs.includesStock(id.namespace(),group+"/"+id.path()+".json")||exists(packs,group,id))present.add(id);
            else changed=true;
        }
        var fragments=packs.tagFragments(group);
        if(!fragments.isEmpty())changed=true;
        long entries=0;
        for(var fragment:fragments)entries+=fragment.declaration().entries().size();
        if(fragments.size()>128||entries>16_384)throw new IOException("selected stock worldgen tag graph exceeds holder bounds: "+group);
        for(var name:stock.tagNames)
            if(!packs.includesStock(name.namespace(),"tags/"+group+"/"+name.path()+".json"))changed=true;
        var known=Set.copyOf(stock.names);
        for(var fragment:fragments)for(var edge:fragment.declaration().entries())
            if(!edge.tag()&&!known.contains(edge.id())&&exists(packs,group,edge.id()))
                throw new IOException("new worldgen holder is unsupported: "+MINECRAFT+group+" / "+text(edge.id()));
        if(!changed)return new Effective(known,stock.tagNames,Set.of(),false);
        var bound=packs.tags(group,List.of(stock.stockTags)).tags().bind(present,true);
        var tags=new HashSet<PackResourceStacks.Id>();
        for(var tag:bound.tags())tags.add(tag.name());
        return new Effective(Set.copyOf(present),Set.copyOf(tags),Set.copyOf(bound.unbound()),true);
    }

    private static boolean exists(ServerDataPacks packs,String group,PackResourceStacks.Id id){
        return packs.hasCapturedResource(id.namespace(),group+"/"+id.path()+".json");
    }

    private static void require(ServerDataPacks packs,String group,String name,boolean tag,
                                Map<String,Effective> effective,Map<String,Set<PackResourceStacks.Id>> missingValues,
                                Map<String,Set<PackResourceStacks.Id>> missingTags)throws IOException{
        var id=key(name);var graph=effective.get(group);
        if(tag){
            if(!graph.tags.contains(id))missingTags.computeIfAbsent(group,ignored->new TreeSet<>()).add(id);
        }else if(!graph.present.contains(id)){
            if(exists(packs,group,id))throw new IOException("new worldgen holder is unsupported: "+MINECRAFT+group+" / "+name);
            missingValues.get(group).add(id);
        }
    }

    private static IOException unbound(String group,String kind,Set<PackResourceStacks.Id> missing){
        return new IOException("Unbound "+kind+" in registry ResourceKey[minecraft:root / "+MINECRAFT+group+"]: "+
                missing.stream().map(StockWorldgenHolders::text).toList());
    }

    private static Catalog load(){
        var names=new LinkedHashMap<String,List<PackResourceStacks.Id>>();
        var files=new HashMap<String,List<PackResourceStacks.Entry<byte[]>>>();
        var tagNames=new HashMap<String,Set<PackResourceStacks.Id>>();
        var bound=new HashMap<String,Map<PackResourceStacks.Id,List<PackResourceStacks.Id>>>();
        var sources=new ArrayList<Source>();int total=0;
        try(var stream=StockWorldgenHolders.class.getResourceAsStream("/calcite/pack/stock-worldgen-holders-26.4.1.tsv")){
            if(stream==null)throw new IOException("missing stock named holder source");
            var reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\\t",-1);
                switch(f[0]){
                    case "entry" -> {
                        check(f.length==3&&GROUPS.contains(f[1]),"entry");
                        names.computeIfAbsent(f[1],g->new ArrayList<>()).add(key(f[2]));
                    }
                    case "tag" -> {
                        check(f.length==5&&GROUPS.contains(f[1])&&(f[3].equals("0")||f[3].equals("1")),"tag");
                        var id=key(f[2]);check(tagNames.computeIfAbsent(f[1],g->new HashSet<>()).add(id),"duplicate tag");
                        // The generated table contains only native holder
                        // names/flags, not the original archive documents.
                        var json=new StringJoiner(",", "{\"replace\":"+(f[3].equals("1")?"true":"false")+",\"values\":[","]}");
                        if(!f[4].isEmpty())for(String edge:f[4].split(",")){
                            check(edge.startsWith("+")||edge.startsWith("-"),"tag edge");
                            String member=edge.substring(1);reference(member);
                            if(edge.startsWith("-"))json.add("{\"id\":\""+member+"\",\"required\":false}");
                            else json.add("\""+member+"\"");
                        }
                        var file=new PackResourceStacks.Id(id.namespace(),"tags/"+f[1]+"/"+id.path()+".json");
                        files.computeIfAbsent(f[1],g->new ArrayList<>()).add(new PackResourceStacks.Entry<>(file,json.toString().getBytes(StandardCharsets.UTF_8)));
                    }
                    case "bound" -> {
                        check(f.length==4&&GROUPS.contains(f[1]),"bound");
                        var values=f[3].isEmpty()?List.<PackResourceStacks.Id>of():Arrays.stream(f[3].split(",")).map(StockWorldgenHolders::key).toList();
                        check(bound.computeIfAbsent(f[1],g->new HashMap<>()).put(key(f[2]),values)==null,"duplicate bound tag");
                    }
                    case "ref" -> {
                        check(f.length==5&&OWNERS.contains(f[1])&&GROUPS.contains(f[3]),"ref");key(f[2]);
                        var refs=List.of(f[4].split(","));refs.forEach(StockWorldgenHolders::reference);
                        check(Set.copyOf(refs).size()==refs.size(),"duplicate holder");total+=refs.size();
                        sources.add(new Source(f[1],f[2],f[3],refs));
                    }
                    default -> throw new IOException("invalid stock named holder row");
                }
            }
            check(total==2941,"reference inventory");
            var out=new LinkedHashMap<String,Group>();
            for(String group:GROUPS){
                var ids=List.copyOf(names.get(group));var tags=Set.copyOf(tagNames.getOrDefault(group,Set.of()));
                int expected=switch(group){case "worldgen/carver"->4;case "worldgen/placed_feature"->299;default->52;};
                check(ids.size()==expected&&Set.copyOf(ids).size()==expected&&
                        tags.size()==(group.equals("worldgen/structure")?33:0),"group inventory");
                var pack=PackResourceStacks.index(files.getOrDefault(group,List.of()),List.of(),List.of());
                var nativeBound=Map.copyOf(bound.getOrDefault(group,Map.of()));
                var decoded=calcite.registry.RegistryTagDeclarations.collect("tags/"+group,
                        PackResourceStacks.stacks(List.of(pack),"tags/"+group,".json"),index->"vanilla");
                var actual=decoded.tags().bind(ids,true);var map=new HashMap<PackResourceStacks.Id,List<PackResourceStacks.Id>>();
                for(var tag:actual.tags())map.put(tag.name(),tag.values().stream().map(ids::get).toList());
                check(decoded.errors().isEmpty()&&actual.unbound().isEmpty()&&actual.errors().isEmpty()&&map.equals(nativeBound),"native stock tag graph");
                out.put(group,new Group(ids,pack,tags));
            }
            return new Catalog(Map.copyOf(out),List.copyOf(sources));
        }catch(IOException|RuntimeException invalid){throw new IllegalStateException("stock named holder facts unavailable",invalid);}
    }

    private static void check(boolean ok,String why)throws IOException{if(!ok)throw new IOException("invalid stock named holder "+why);}
    private static void reference(String name){key(name.startsWith("#")?name.substring(1):name);}
    private static PackResourceStacks.Id key(String name){
        if(!OrdinaryRegistryCodec.identifier(name).equals(name))throw new IllegalArgumentException("invalid named holder");
        int colon=name.indexOf(':');return new PackResourceStacks.Id(name.substring(0,colon),name.substring(colon+1));
    }
    private static String text(PackResourceStacks.Id id){return id.namespace()+":"+id.path();}
}
