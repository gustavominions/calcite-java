package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Structure geometry visible after a stock full chunk loads, not a scan of an unloaded region. */
public final class SavedStructureIndex {
    // Complete official 26.4.1 structure registry (native Structures.read).
    private static final Set<String> STOCK=Set.of(
            "abandoned_camp_bamboo_jungle","abandoned_camp_birch_forest","abandoned_camp_cherry_grove","abandoned_camp_dappled_forest",
            "abandoned_camp_flower_forest","abandoned_camp_forest","abandoned_camp_meadow","abandoned_camp_old_growth_birch_forest",
            "abandoned_camp_old_growth_pine_taiga","abandoned_camp_old_growth_spruce_taiga","abandoned_camp_pale_garden","abandoned_camp_savanna",
            "abandoned_camp_snowy_taiga","abandoned_camp_sparse_jungle","abandoned_camp_swamp","abandoned_camp_taiga",
            "abandoned_camp_windswept_forest","abandoned_camp_wooded_badlands","ancient_city","bastion_remnant",
            "buried_treasure","desert_pyramid","end_city","fortress",
            "igloo","jungle_pyramid","mansion","mineshaft",
            "mineshaft_mesa","monument","nether_fossil","ocean_ruin_cold",
            "ocean_ruin_warm","pillager_outpost","ruined_portal","ruined_portal_desert",
            "ruined_portal_jungle","ruined_portal_mountain","ruined_portal_nether","ruined_portal_ocean",
            "ruined_portal_swamp","shipwreck","shipwreck_beached","stronghold",
            "swamp_hut","trail_ruins","trial_chambers","village_desert",
            "village_plains","village_savanna","village_snowy","village_taiga");
    // BuiltInRegistries.STRUCTURE_PIECE, registry 45.
    private static final Set<String> PIECES=Set.of(
            "mscorridor","mscrossing","msroom","msstairs","nebcr","nebef","nebs","neccs","nectb","nece","nescsc","nesclt",
            "nesc","nescrt","necsr","nemt","nerc","nesr","nestart","shcc","shfc","sh5c","shlt","shli","shpr","shph","shrt",
            "shrc","shsd","shstart","shs","shssd","tejp","orp","iglu","rupo","tesh","tedp","omb","omcr","omdxr","omdxyr",
            "omdyr","omdyzr","omdzr","omentry","ompenthouse","omsimple","omsimplet","omwr","ecp","wmp","btp","shipwreck","nefos","jigsaw");
    private static final Set<String> JIGSAW_RENAMES=Set.of("nvi","pcp","bastionremnant","runtime");
    private static final Set<String> ROTATIONS=Set.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90");
    private static final Set<String> MIRRORS=Set.of("NONE","LEFT_RIGHT","FRONT_BACK");
    private static final Set<String> PORTALS=Set.of("on_land_surface","partly_buried","on_ocean_floor","in_mountain","underground","in_nether");
    private static final Set<String> TEMPLATES=Set.of("rupo","iglu","shipwreck","nefos","orp","ecp","wmp");
    private static final Set<String> DOORS=Set.of("OPENING","WOOD_DOOR","GRATES","IRON_DOOR");
    private static final SavedStructureIndex EMPTY=new SavedStructureIndex(Map.of(),Map.of());

    private record Start(StructureStarts.Box whole,List<StructureStarts.Box> pieces) {}
    private final Map<String,Start> starts;
    private final Map<String,List<Long>> refs;
    private final List<String> referenceNames;
    private SavedStructureIndex(Map<String,Start> starts,Map<String,List<Long>> refs) {
        this.starts=starts;this.refs=refs;referenceNames=List.copyOf(refs.keySet());
    }

    /** Valid starts in a loaded column; native StructureCheck distinguishes these from raw disk keys. */
    public Set<String> startNames() { return Set.copyOf(starts.keySet()); }

    /** Raw saved-start compound keys, even when their pieces would not load; the search filters its registry. */
    public static Optional<Set<String>> rawStartNames(CompoundTag structures) {
        if(!(structures.children().get("starts") instanceof CompoundTag all))return Optional.empty();
        var names=new HashSet<String>();
        for(var entry:all.children().entrySet()){
            String id=BlockEntitySaveOracle.parseId(entry.getKey()).id();
            if(id!=null&&entry.getValue() instanceof CompoundTag)names.add(id);
        }
        return Optional.of(Set.copyOf(names));
    }
    public List<String> referenceNames() { return referenceNames; }
    public List<Long> references(String name) { return refs.getOrDefault(name,List.of()); }
    public boolean contains(String name,int x,int y,int z,boolean byPiece) {
        return contains(name,x,y,z,byPiece,0);
    }
    public boolean contains(String name,int x,int y,int z,boolean byPiece,int padding) {
        var start=starts.get(name);
        if(start==null||!inside(start.whole,x,y,z,byPiece?0:padding))return false;
        if(!byPiece)return true;
        for(var box:start.pieces)if(inside(box,x,y,z,0))return true;
        return false;
    }
    private static boolean inside(StructureStarts.Box b,int x,int y,int z,int padding) {
        return x>=b.minX()-padding&&x<=b.maxX()+padding&&y>=b.minY()-padding&&y<=b.maxY()+padding
                &&z>=b.minZ()-padding&&z<=b.maxZ()+padding;
    }

    static SavedStructureIndex read(ChunkPos pos,Tag tag) {return read(pos,tag,true,null);}
    static SavedStructureIndex readStarts(ChunkPos pos,Tag tag) {return read(pos,tag,false,null);}
    static SavedStructureIndex read(ChunkPos pos,Tag tag,boolean includeReferences,SavedTemplateGeometry templates) {
        if(!(tag instanceof CompoundTag root)) return EMPTY;
        if(!(root.children().get("starts") instanceof CompoundTag st && !st.children().isEmpty())
                && !(root.children().get("References") instanceof CompoundTag refs && !refs.children().isEmpty()))return EMPTY;
        var starts=new HashMap<String,Start>();
        if(root.children().get("starts") instanceof CompoundTag held) for(var entry:vanillaEntries(held)) {
            String name=stock(entry.getKey());
            if(name==null || !(entry.getValue() instanceof CompoundTag saved))continue;
            var start=readStart(name,saved,templates);
            if(start!=null && starts.putIfAbsent(name,start)!=null)
                throw new IllegalArgumentException("Multiple entries with same key: "+name);
        }
        var refs=new HashMap<String,List<Long>>();
        if(includeReferences&&root.children().get("References") instanceof CompoundTag held) for(var entry:vanillaEntries(held)) {
            String name=stock(entry.getKey());
            if(name==null || !(entry.getValue() instanceof LongArrayTag a))continue;
            long[] keys=a.value(); int near=0;
            for(long key:keys) {
                var p=ChunkPos.unpack(key);
                if(Math.max(Math.abs(pos.x()-p.x()),Math.abs(pos.z()-p.z()))<=8)keys[near++]=key;
            }
            if(near==0)continue;
            var ordered=new StructureReferences.OrderedKeys(near);
            for(int i=0;i<near;i++)ordered.add(keys[i]);
            refs.put(name,List.copyOf(ordered.values()));
        }
        return starts.isEmpty()&&refs.isEmpty()?EMPTY:new SavedStructureIndex(starts,refs);
    }

    // A loaded NBT compound uses HashMap iteration, not the order of keys in the region file.
    private static Set<Map.Entry<String,Tag>> vanillaEntries(CompoundTag tag) {
        var map=new HashMap<String,Tag>();
        tag.children().forEach(map::put);
        return map.entrySet();
    }

    static String stock(String key) {
        String id=BlockEntitySaveOracle.parseId(key).id();
        return id!=null && id.startsWith("minecraft:") && STOCK.contains(id.substring(10))?id:null;
    }
    static boolean knownPiece(String kind) {return PIECES.contains(kind);}

    static String pieceKind(String id) {
        String name=BlockEntitySaveOracle.parseId(id.toLowerCase(Locale.ROOT)).id();
        if(name==null||!name.startsWith("minecraft:"))return null;
        String kind=name.substring(10);
        return JIGSAW_RENAMES.contains(kind)?"jigsaw":kind;
    }

    private static Start readStart(String structure,CompoundTag data,SavedTemplateGeometry templates) {
        if(!(data.children().get("Children") instanceof ListTag list))return null;
        var boxes=new ArrayList<StructureStarts.Box>();
        StructureStarts.Box whole=null;
        for(var child:list.elements()) {
            if(!(child instanceof CompoundTag part))continue;
            var fields=part.children();
            String name=text(fields,"id").toLowerCase(Locale.ROOT);
            String id=BlockEntitySaveOracle.parseId(name).id();
            if(id==null)return null;
            if(!id.startsWith("minecraft:"))continue;
            String kind=id.substring(10);
            if(JIGSAW_RENAMES.contains(kind))kind="jigsaw";
            if(!PIECES.contains(kind) || !fieldsLoad(kind,fields))continue;
            int[] b=new BlockEntitySaveOracle.Reader(fields).vector("BB",6);
            if(b==null)continue;
            var box=new StructureStarts.Box(Math.min(b[0],b[3]),Math.min(b[1],b[4]),Math.min(b[2],b[5]),
                    Math.max(b[0],b[3]),Math.max(b[1],b[4]),Math.max(b[2],b[5]));
            if(templates!=null)box=templates.piece(kind,fields,box);
            boxes.add(box);whole=StructureBeardifier.enclose(whole,box);
        }
        if(whole==null)return null;
        if(templates!=null&&templates.stockMonument(structure)) {
            var first=boxes.getFirst();
            var building=new StructureStarts.Box(first.minX(),39,first.minZ(),first.minX()+57,61,first.minZ()+57);
            return new Start(building,List.of(building));
        }
        return new Start(whole,List.copyOf(boxes));
    }

    static boolean fieldsLoad(String kind,Map<String,Tag> m) {
        if(kind.startsWith("sh")&&!kind.equals("shipwreck"))return DOORS.contains(text(m,"EntryDoor"));
        if(kind.equals("jigsaw"))return ROTATIONS.contains(text(m,"rotation"))&&SavedPoolElement.box(m.get("pool_element"))==SavedPoolElement.Box.PRESENT;
        if(!TEMPLATES.contains(kind))return true;
        if(kind.equals("orp") && !Set.of("WARM","COLD").contains(text(m,"BiomeType")))return false;
        if(kind.equals("wmp") && !MIRRORS.contains(text(m,"Mi")))return false;
        if(kind.equals("rupo") && (!MIRRORS.contains(text(m,"Mirror")) || !PORTALS.contains(text(m,"VerticalPlacement"))
                || !(m.get("Properties") instanceof CompoundTag)))return false;
        if(!ROTATIONS.contains(text(m,kind.equals("rupo")?"Rotation":"Rot")))return false;
        String template=text(m,"Template");
        if(kind.equals("wmp"))template="minecraft:woodland_mansion/"+template;
        if(kind.equals("ecp"))template="minecraft:end_city/"+template;
        return BlockEntitySaveOracle.parseId(template).id()!=null;
    }

    static String text(Map<String,Tag> m,String field){return m.get(field) instanceof StringTag t?t.value():"";}
}
