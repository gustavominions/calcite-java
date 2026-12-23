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

    boolean stockMonument(String name) {
        // Geometry is known to be this square independently of the loaded/drawn orientation.
        String path="worldgen/structure/monument.json";
        return name.equals("minecraft:monument")&&packs.includesStock("minecraft",path)&&packs.resource("minecraft",path).isEmpty();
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
