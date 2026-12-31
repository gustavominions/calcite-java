package calcite.world;

import calcite.pack.ServerDataPacks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** The saved-start loader needs dimensions, not the generator or decoded placement palettes. */
final class SavedTemplateGeometry {
    private static final int LIMIT=2<<20;
    private static final LinkOption NOFOLLOW=LinkOption.NOFOLLOW_LINKS;
    private static final StructureAssets.TemplateSize EMPTY=new StructureAssets.TemplateSize(0,0,0);
    private final StructureAssets assets;
    private final ServerDataPacks packs;
    private final Path generated;
    private final Map<String,StructureAssets.TemplateSize> sizes=new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,StructureAssets.TemplateSize> oldest){
            return size()>4096;
        }
    };

    SavedTemplateGeometry(StructureAssets assets,ServerDataPacks packs,Path generated){
        this.assets=assets;this.packs=packs;this.generated=generated;
    }
    SavedStructureIndex index(ChunkNbtDocument document){return document.structureGeometry(this);}

    /** A verified ordinary hand-built stock source has no selected-pack
     * change, template/provider dependency, or unrecognized piece family.
     * This is narrower than the generic saved geometry lookup. */
    boolean stockHandBuiltReloadPiece(String name,String kind){
        if(!name.equals(SavedStructureIndex.stock(name))||!assets.registryOrder().contains(name)
                ||packs.hasWorldChanges())return false;
        String resource="worldgen/structure/"+name.substring(10)+".json";
        if(!packs.includesStock("minecraft",resource)||packs.resource("minecraft",resource).isPresent())return false;
        return switch(SurfaceAssets.text(assets.definition(name).get("type"))){
            case "minecraft:mineshaft" -> name.equals("minecraft:mineshaft")
                    &&java.util.Set.of("msroom","mscorridor","mscrossing","msstairs").contains(kind);
            case "minecraft:stronghold" -> name.equals("minecraft:stronghold")&&StrongholdPlacement.supports("minecraft:"+kind);
            default -> false; // other families and foreign/template loaders untouched
        };
    }

    boolean stockMonument(String name) {
        // Geometry is known to be this square independently of the loaded/drawn orientation.
        String path="worldgen/structure/monument.json";
        return name.equals("minecraft:monument")&&packs.includesStock("minecraft",path)&&packs.resource("minecraft",path).isEmpty();
    }

    boolean stockStrongholdStructure(String name){
        String resource="worldgen/structure/stronghold.json";
        return name.equals("minecraft:stronghold")&&assets.registryOrder().contains(name)
                &&"minecraft:stronghold".equals(assets.definition(name).get("type"))
                &&packs.includesStock("minecraft",resource)&&packs.resource("minecraft",resource).isEmpty();
    }

    /** The two official ordinary mineshaft definitions; a selected-pack
     * replacement is not evidence of old native stock geometry. */
    int stockMineshaftType(String name){
        int type=switch(name){
            case "minecraft:mineshaft" -> 0;
            case "minecraft:mineshaft_mesa" -> 1;
            default -> -1;
        };
        if(type<0||!assets.registryOrder().contains(name))return -1;
        String resource="worldgen/structure/"+name.substring(10)+".json";
        var definition=assets.definition(name);
        return "minecraft:mineshaft".equals(definition.get("type"))
                &&(type==1?"mesa":"normal").equals(definition.get("mineshaft_type"))
                &&packs.includesStock("minecraft",resource)&&packs.resource("minecraft",resource).isEmpty()?type:-1;
    }

    /** The remaining ordinary single-piece Overworld structures. The
     * canonical piece may have moved vertically during native placement. */
    String stockScatteredKind(String name){
        String kind=switch(name){
            case "minecraft:desert_pyramid" -> "tedp";
            case "minecraft:jungle_pyramid" -> "tejp";
            case "minecraft:swamp_hut" -> "tesh";
            case "minecraft:buried_treasure" -> "btp";
            case "minecraft:monument" -> "omb";
            default -> null;
        };
        if(kind==null||!assets.registryOrder().contains(name))return null;
        String type=switch(kind){
            case "tejp" -> "minecraft:jungle_temple";
            case "omb" -> "minecraft:ocean_monument";
            default -> name;
        };
        String resource="worldgen/structure/"+name.substring(10)+".json";
        return type.equals(assets.definition(name).get("type"))
                &&packs.includesStock("minecraft",resource)&&packs.resource("minecraft",resource).isEmpty()?kind:null;
    }

    /** Exact ordinary Overworld template family, using the current stock
     * definition and no generated or selected-pack replacement. */
    String stockTemplateStructure(String name){
        if(!name.startsWith("minecraft:")||!assets.registryOrder().contains(name))return null;
        String resource="worldgen/structure/"+name.substring(10)+".json";
        if(!packs.includesStock("minecraft",resource)||packs.resource("minecraft",resource).isPresent())return null;
        return switch(SurfaceAssets.text(assets.definition(name).get("type"))){
            case "minecraft:igloo" -> "iglu";
            case "minecraft:shipwreck" -> "shipwreck";
            case "minecraft:ocean_ruin" -> "orp";
            case "minecraft:ruined_portal" -> name.equals("minecraft:ruined_portal_nether")?null:"rupo";
            case "minecraft:woodland_mansion" -> "wmp";
            default -> null;
        };
    }

    boolean stockTemplatePiece(String kind,Map<String,Tag> fields,StockStructureTemplates templates){
        String raw=SavedStructureIndex.text(fields,"Template");
        String name=kind.equals("wmp")?"minecraft:woodland_mansion/"+raw:raw;
        String prefix=switch(kind){
            case "iglu" -> "igloo/";
            case "shipwreck" -> "shipwreck/";
            case "orp" -> "underwater_ruin/";
            case "rupo" -> "ruined_portal/";
            case "wmp" -> "woodland_mansion/";
            default -> null;
        };
        if(prefix==null||!name.startsWith("minecraft:"+prefix)||!canonicalStockPath(name.substring(10))
                ||!assets.hasTemplate(name))return false;
        var size=assets.size(name);
        if(size.x()<=0||size.y()<=0||size.z()<=0)return false;
        String resource="structure/"+name.substring(10)+".nbt";
        if(!noGeneratedOverride(generated.resolve("minecraft").resolve(resource))
                ||!packs.includesStock("minecraft",resource)||packs.resource("minecraft",resource).isPresent())return false;
        try{
            var template=templates.template(name);
            return template.sizeX()==size.x()&&template.sizeY()==size.y()&&template.sizeZ()==size.z();
        }catch(UnsupportedOperationException unknown){return false;}
    }

    /** Strict stock-only saved jigsaw source: a current world override or
     * unrecognized template/processor is not authority to reconstruct an
     * older physical start. No placement/template decoding is done. */
    boolean stockJigsawStructure(String name){
        if(!name.startsWith("minecraft:")||!assets.registryOrder().contains(name))return false;
        String resource="worldgen/structure/"+name.substring(10)+".json";
        return "minecraft:jigsaw".equals(assets.definition(name).get("type"))
                &&packs.includesStock("minecraft",resource)&&packs.resource("minecraft",resource).isEmpty();
    }

    boolean stockJigsawElement(Tag data,StockStructureTemplates templates,FeatureFacts facts){
        if(!(data instanceof CompoundTag row))return false;
        var fields=row.children();
        String type=id(fields.get("element_type"));
        String projection=SavedStructureIndex.text(fields,"projection");
        if(type==null||!java.util.Set.of("rigid","terrain_matching").contains(projection))return false;
        return switch(type){
            case "minecraft:single_pool_element","minecraft:legacy_single_pool_element" -> {
                if(!fields.keySet().equals(java.util.Set.of("element_type","location","processors","projection"))
                        ||!(fields.get("location") instanceof StringTag location))yield false;
                String name=location.value();
                if(!name.startsWith("minecraft:")||!assets.hasTemplate(name)||!canonicalStockPath(name.substring(10)))yield false;
                var size=assets.size(name);
                if(size.x()<=0||size.y()<=0||size.z()<=0)yield false;
                String resource="structure/"+name.substring(10)+".nbt";
                if(!noGeneratedOverride(generated.resolve("minecraft").resolve(resource))
                        ||!packs.includesStock("minecraft",resource)||packs.resource("minecraft",resource).isPresent())yield false;
                var processors=fields.get("processors");
                if(SavedTemplateStarts.emptyInlineProcessors(processors))yield true;
                if(!(processors instanceof StringTag processor))yield false;
                String proc=processor.value();
                if(!proc.startsWith("minecraft:")||!canonicalStockPath(proc.substring(10)))yield false;
                String processorPath="worldgen/processor_list/"+proc.substring(10)+".json";
                if(!packs.includesStock("minecraft",processorPath)||packs.resource("minecraft",processorPath).isPresent())yield false;
                try{templates.processors(proc);yield true;}
                catch(UnsupportedOperationException unknown){yield false;}
            }
            case "minecraft:list_pool_element" -> fields.keySet().equals(java.util.Set.of("element_type","projection","elements"))
                    &&fields.get("elements") instanceof ListTag children&&!children.elements().isEmpty()
                    &&children.elements().stream().allMatch(child->stockJigsawElement(child,templates,facts));
            case "minecraft:feature_pool_element" -> {
                if(!fields.keySet().equals(java.util.Set.of("element_type","projection","feature"))
                        ||!(fields.get("feature") instanceof StringTag feature))yield false;
                String name=feature.value();
                if(!name.startsWith("minecraft:")||!canonicalStockPath(name.substring(10))
                        ||facts.findDefinition("placed_feature",name)==null)yield false;
                String resource="worldgen/placed_feature/"+name.substring(10)+".json";
                yield packs.includesStock("minecraft",resource)&&packs.resource("minecraft",resource).isEmpty();
            }
            case "minecraft:empty_pool_element" -> fields.keySet().equals(java.util.Set.of("element_type","projection"));
            default -> false;
        };
    }

    private static boolean canonicalStockPath(String path){
        for(var part:path.split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))return false;
        return true;
    }

    private boolean noGeneratedOverride(Path file){
        try{
            for(Path parent=file.getParent();parent!=null;parent=parent.getParent()){
                if(!Files.readAttributes(parent,BasicFileAttributes.class,NOFOLLOW).isDirectory())return false;
                if(parent.equals(generated))break;
            }
            return Files.notExists(file,NOFOLLOW);
        }catch(NoSuchFileException missing){return true;}
        catch(IOException unavailable){return false;}
    }

    StructureStarts.Box piece(String kind,Map<String,Tag> fields,StructureStarts.Box saved) {
        var resolved=loadedBox(kind,fields);
        return resolved==null?saved:resolved;
    }

    /** Null means this geometry cannot be reconstructed from the supported saved assets. */
    StructureStarts.Box loadedBox(String kind,Map<String,Tag> fields) {
        if(kind.equals("jigsaw")) {
            int turn=turn(SavedStructureIndex.text(fields,"rotation"));
            return element(fields.get("pool_element"),integer(fields,"PosX"),integer(fields,"PosY"),
                    integer(fields,"PosZ"),turn);
        }
        String name=SavedStructureIndex.text(fields,"Template");
        switch(kind) {
            case "wmp" -> name="minecraft:woodland_mansion/"+name;
            case "ecp" -> name="minecraft:end_city/"+name;
            case "rupo","iglu","shipwreck","nefos","orp" -> {}
            default -> {return null;}
        }
        var size=size(name);
        if(size==null)return null;
        int mirror=mirror(SavedStructureIndex.text(fields,switch(kind){case "wmp"->"Mi";case "rupo"->"Mirror";default->"";}));
        int turn=turn(SavedStructureIndex.text(fields,kind.equals("rupo")?"Rotation":"Rot"));
        int px=0,pz=0;
        switch(kind) {
            case "iglu" -> {
                if(name.endsWith("/bottom")){px=3;pz=7;}
                else if(name.endsWith("/middle")){px=1;pz=1;}
                else{px=3;pz=5;}
            }
            case "shipwreck" -> {px=4;pz=15;}
            case "rupo" -> {px=size.x()/2;pz=size.z()/2;}
        }
        return bounds(size,integer(fields,"TPX"),integer(fields,"TPY"),integer(fields,"TPZ"),turn,mirror,px,pz);
    }

    private StructureStarts.Box element(Tag data,int x,int y,int z,int turn){
        if(!(data instanceof CompoundTag tag))return null;
        var fields=tag.children();
        String type=id(fields.get("element_type"));
        if(type==null)return null;
        return switch(type) {
            case "minecraft:feature_pool_element" -> new StructureStarts.Box(x,y,z,x,y,z);
            case "minecraft:single_pool_element","minecraft:legacy_single_pool_element" -> {
                var size=size(SavedStructureIndex.text(fields,"location"));
                yield size==null?null:bounds(size,x,y,z,turn,0,0,0);
            }
            case "minecraft:list_pool_element" -> {
                StructureStarts.Box box=null;
                if(!(fields.get("elements") instanceof ListTag children))yield null;
                for(Tag child:children.elements()){
                    if(child instanceof CompoundTag c&&"minecraft:empty_pool_element".equals(id(c.children().get("element_type"))))continue;
                    var b=element(child,x,y,z,turn);
                    if(b==null)yield null;
                    box=StructureBeardifier.enclose(box,b);
                }
                yield box;
            }
            default -> null;
        };
    }

    private static StructureStarts.Box bounds(StructureAssets.TemplateSize s,int x,int y,int z,int turn,int mirror,int px,int pz){
        int[] a=StructureStarts.transform(0,0,turn,px,pz);
        int[] b=StructureStarts.transform((mirror==2?-1:1)*(s.x()-1),(mirror==1?-1:1)*(s.z()-1),turn,px,pz);
        return new StructureStarts.Box(x+Math.min(a[0],b[0]),y+Math.min(0,s.y()-1),z+Math.min(a[1],b[1]),
                x+Math.max(a[0],b[0]),y+Math.max(0,s.y()-1),z+Math.max(a[1],b[1]));
    }

    private synchronized StructureAssets.TemplateSize size(String raw) {
        String name=BlockEntitySaveOracle.parseId(raw).id();
        if(name==null)return null;
        var known=sizes.get(name);if(known!=null)return known;
        var found=load(name);
        if(found!=null)sizes.put(name,found);
        return found;
    }

    private StructureAssets.TemplateSize load(String name) {
        int colon=name.indexOf(':');
        String namespace=name.substring(0,colon),path=name.substring(colon+1),resource="structure/"+path+".nbt";
        for(String part:path.split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))return EMPTY;
        if(namespace.equals(".")||namespace.equals(".."))return EMPTY;
        // Never follow links in a generated template's path.
        try {
            Path file=generated.resolve(namespace).resolve(resource);
            for(Path parent=file.getParent();parent!=null;parent=parent.getParent()){
                if(!Files.readAttributes(parent,BasicFileAttributes.class,NOFOLLOW).isDirectory())return null;
                if(parent.equals(generated))break;
            }
            var attrs=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW);
            if(!attrs.isRegularFile()||attrs.size()>LIMIT)return null;
            try(var input=Files.newInputStream(file,NOFOLLOW)){return decode(input);}
            catch(IOException unreadable){/* native tries the resource layer next */}
        }catch(NoSuchFileException missing){/* resource layer */}
        catch(IOException failure){return null;}
        var custom=packs.resource(namespace,resource);
        if(custom.isPresent()){
            byte[] data=custom.orElseThrow();
            if(data.length>LIMIT)return null;
            try(var input=new ByteArrayInputStream(data)){return decode(input);}
            catch(IOException unreadable){return EMPTY;}
        }
        return packs.includesStock(namespace,resource)&&assets.hasTemplate(name)?assets.size(name):EMPTY;
    }

    private static StructureAssets.TemplateSize decode(InputStream input)throws IOException{
        byte[] body;
        try(var gzip=new GZIPInputStream(input)){body=gzip.readNBytes(LIMIT+1);}
        if(body.length>LIMIT)throw new IOException("template exceeds bound");
        var parsed=NbtCodec.readNamed(body,new NbtCodec.Limits(32,262144,LIMIT,32768)).tag();
        if(!(parsed instanceof CompoundTag c))throw new IOException("template is not a compound");
        // Older structure templates would need the datafix loader before their size is trusted.
        if(integer(c.children(),"DataVersion")<ChunkNbtDocument.DATA_VERSION_26_4_1)return null;
        if(!(c.children().get("size") instanceof ListTag l)||l.elements().size()!=3)return EMPTY;
        var xyz=new int[3];
        for(int i=0;i<3;i++){
            var n=BlockEntitySaveOracle.number(l.elements().get(i));
            if(n==null)return EMPTY;
            xyz[i]=n.intValue();
        }
        return new StructureAssets.TemplateSize(xyz[0],xyz[1],xyz[2]);
    }

    private static int integer(Map<String,Tag> fields,String key){
        return SavedTemplateStarts.integer(fields,key);
    }
    private static String id(Tag tag){return tag instanceof StringTag s?BlockEntitySaveOracle.parseId(s.value()).id():null;}
    private static int turn(String name){return switch(name){case "CLOCKWISE_90"->1;case "CLOCKWISE_180"->2;case "COUNTERCLOCKWISE_90"->3;default->0;};}
    private static int mirror(String name){return switch(name){case "LEFT_RIGHT"->1;case "FRONT_BACK"->2;default->0;};}
}
