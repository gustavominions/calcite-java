package calcite.world;

import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Read-only saved world views from native render/{cells,map,world}.calx.
 * Keep only one decoded tile and the north-edge heights of adjacent region rows. */
public final class SavedMapRenderer {
    private static final int VERSION=ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static final int NOTHING=Integer.MIN_VALUE, MOST_REGION=58594;
    private static final long MAX_PIXELS=67108864L;
    private static final Pattern REGION=Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    public enum View { BLOCKS, BIOMES, HEIGHTS }
    public record Area(int x1,int z1,int x2,int z2){
        public Area {
            if(x1>x2||z1>z2||x1< -30000128||z1< -30000128||x2>30000639||z2>30000639)
                throw new IllegalArgumentException("invalid map bounds");
        }
        public int width(int scale){return (x2-x1)/scale+1;}
        public int height(int scale){return (z2-z1)/scale+1;}
    }
    public record Drawn(BufferedImage image,Area area,int chunks,int unreadable,int newer){}
    private record Region(int x,int z,byte[] header,boolean readable) {
        boolean present(int index){
            int i=index*4;
            return !readable||(i+3<header.length&&(header[i]|header[i+1]|header[i+2]|header[i+3])!=0);
        }
    }
    private record Look(int rgb,int kind){
        static final Look CLEAR=new Look(0,0);
    }
    private static final int SOLID=1,WATER=2,ROOF=3;
    private record Grid<T>(List<T> values,BitStorage which,int each){
        T at(int x,int y,int z,T fallback){
            int n=16/each,i=which==null?0:which.get(((y/each)*n+z/each)*n+x/each);
            return i<values.size()?values.get(i):fallback;
        }
        static <T> Grid<T> read(Tag entry,int least,int each,java.util.function.Function<Tag,T> decode){
            if(!(entry instanceof CompoundTag tag)||!(tag.children().get("palette") instanceof ListTag list)
                    ||list.elements().isEmpty())throw new IllegalArgumentException("invalid render palette");
            var values=list.elements().stream().map(decode).toList();
            if(values.size()==1)return new Grid<>(values,null,each);
            if(!(tag.children().get("data") instanceof LongArrayTag data))throw new IllegalArgumentException("missing palette data");
            int n=16/each, bits=Math.max(least,32-Integer.numberOfLeadingZeros(values.size()-1));
            return new Grid<>(values,new BitStorage(bits,n*n*n,data.value()),each);
        }
    }
    private record Layer(Grid<Look> blocks,Grid<Integer> biomes,boolean clear){}
    private record Top(int y,int color,int depth){}
    private record Cells(int bottom,Layer[] layers){
        Look at(int x,int y,int z){
            int i=(y>>4)-bottom;return i<0||i>=layers.length||layers[i]==null?Look.CLEAR:layers[i].blocks.at(x,y&15,z,Look.CLEAR);
        }
        Top surface(int x,int z){
            Top roof=null;boolean open=false;
            for(int i=layers.length-1;i>=0;i--){
                Layer layer=layers[i];
                if(layer==null||layer.clear){open=true;continue;}
                for(int k=15;k>=0;k--){
                    Look look=layer.blocks.at(x,k,z,Look.CLEAR);
                    if(look.kind==0){open=true;continue;}
                    int y=((bottom+i)<<4)+k;
                    if(roof==null&&look.kind==ROOF){roof=new Top(y,look.rgb,0);open=false;continue;}
                    if(roof!=null&&!open)continue;
                    int depth=0;
                    if(look.kind==WATER)while(y-depth>=bottom*16&&at(x,y-depth,z).kind==WATER)depth++;
                    return new Top(y,look.rgb,depth);
                }
            }
            return roof;
        }
        Integer biome(int x,int y,int z){
            Layer layer=layers[(y>>4)-bottom];
            return layer==null||layer.biomes==null?null:layer.biomes.at(x,y&15,z,layer.biomes.values.getFirst());
        }
        Top top(View view,int x,int z){
            Top s=surface(x,z);
            if(view==View.BIOMES){
                int y=s==null?((bottom+layers.length)<<4)-1:s.y;
                Integer color=biome(x,y,z);return color==null?null:new Top(y,color,0);
            }
            return s==null||view==View.BLOCKS?s:new Top(s.y,SavedMapColors.height(s.y),0);
        }
    }
    private static Look block(Tag tag){
        Tag id=tag instanceof CompoundTag c?c.children().get("id"):tag;
        if(!(id instanceof StringTag name))return Look.CLEAR;
        int number;
        try{number=SavedMapColors.stateNumber(VanillaWorldRegistries.v26_4_1().blockStates().decode(tag));}
        catch(IllegalArgumentException invalid){return new Look(SavedMapColors.named(name.value()),SOLID);}
        if(number==0)return Look.CLEAR;
        int kind=switch(name.value()){case "bedrock","minecraft:bedrock"->ROOF;default->number==12?WATER:SOLID;};
        return new Look(SavedMapColors.BLOCKS[number],kind);
    }
    private static int byteValue(Tag tag){
        return switch(tag){case ByteTag x->x.value();case ShortTag x->(byte)x.value();case IntTag x->(byte)x.value();
            case LongTag x->(byte)x.value();case FloatTag x->saturatedByte(x.value());
            case DoubleTag x->saturatedByte(x.value());case null,default->0;};
    }
    private static int saturatedByte(double value){return Math.clamp((int)Math.floor(value),-128,127);}
    private static Integer intValue(Tag tag){
        Number n=ChunkSidecarNbt.number(tag);
        if(n==null)return null;
        return tag instanceof DoubleTag||tag instanceof FloatTag?(int)Math.floor(n.doubleValue()):n.intValue();
    }
    private static Cells cells(ChunkNbtDocument doc){
        var sections=doc.tag().children().get("sections");
        if(!(sections instanceof ListTag list))throw new IllegalArgumentException("missing render sections");
        Layer[] all=new Layer[256];int bottom=256,top=-1;
        List<Tag> entries=list.elements();
        // Like the native map, the first of duplicate section heights wins.
        for(int i=entries.size()-1;i>=0;i--){
            if(!(entries.get(i) instanceof CompoundTag sec))throw new IllegalArgumentException("invalid section");
            Tag blocks=sec.children().get("block_states");
            if(blocks==null)continue;
            int y=byteValue(sec.children().get("Y"))+128;
            Grid<Look> b=Grid.read(blocks,4,1,SavedMapRenderer::block);
            Tag biomes=sec.children().get("biomes");int each=1;
            if(biomes==null){biomes=sec.children().get("noise_biomes");each=4;}
            Grid<Integer> bi=biomes==null?null:Grid.read(biomes,1,each,t->{
                if(!(t instanceof StringTag name))throw new IllegalArgumentException("invalid biome name");
                return SavedMapColors.biome(name.value());
            });
            all[y]=new Layer(b,bi,b.values.stream().allMatch(look->look.kind==0));
            bottom=Math.min(bottom,y);top=Math.max(top,y);
        }
        return bottom>top?null:new Cells(bottom-128,Arrays.copyOfRange(all,bottom,top+1));
    }
    private static boolean finished(ChunkNbtDocument doc,int sourceVersion){
        if(doc.status().orElse("").equals("minecraft:full"))return true;
        if(doc.tag().children().get("retrogen") instanceof CompoundTag r&&r.children().get("target_status") instanceof StringTag s)
            return switch(s.value()){
                case "minecraft:full"->true;
                case "minecraft:spawn"->sourceVersion<1466||byteValue(r.children().get("has_below_zero_retrogen"))!=0;
                case "minecraft:features"->sourceVersion<1466;
                default->false;
            };
        return false;
    }
    private static List<Region> regions(Path folder)throws IOException{
        List<Region> out=new ArrayList<>();
        try(var paths=Files.list(folder)){
            for(Path p:paths.toList()){
                var m=REGION.matcher(p.getFileName().toString());
                if(!m.matches()||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))continue;
                int x,z;
                try{x=Integer.parseInt(m.group(1));z=Integer.parseInt(m.group(2));}
                catch(NumberFormatException e){continue;}
                if(x< -MOST_REGION||x>MOST_REGION||z< -MOST_REGION||z>MOST_REGION
                        ||!p.getFileName().toString().equals("r."+x+"."+z+".mca"))continue;
                byte[] header;
                try(InputStream in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){
                    header=in.readNBytes(4096);out.add(new Region(x,z,header,true));
                }catch(IOException e){out.add(new Region(x,z,new byte[0],false));}
            }
        }
        out.sort(Comparator.comparingInt(Region::z).thenComparingInt(Region::x));
        return out;
    }
    private static Area bounds(List<Region> regions)throws IOException{
        int x1=Integer.MAX_VALUE,z1=x1,x2=Integer.MIN_VALUE,z2=x2;
        for(Region r:regions)for(int i=0;i<1024;i++)if(r.present(i)){
            int x=r.x*512+(i&31)*16,z=r.z*512+(i>>5)*16;
            x1=Math.min(x1,x);z1=Math.min(z1,z);x2=Math.max(x2,x+15);z2=Math.max(z2,z+15);
        }
        if(x1>x2)throw new IOException("no saved chunks");
        return new Area(x1,z1,x2,z2);
    }
    private static int first(int from,int start,int scale,int limit){
        return Math.clamp(-Math.floorDiv(start-from,scale),0,limit);
    }
    private static int[] heights(){
        int[] h=new int[512];Arrays.fill(h,NOTHING);return h;
    }
    public static Drawn draw(Path folder,View view,Area requested,int scale)throws IOException{
        return draw(folder,"minecraft:overworld",view,requested,scale);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area requested,int scale)throws IOException{
        if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");
        var regions=regions(folder);Area saved=bounds(regions),area=requested==null?saved:requested;
        int w=area.width(scale),h=area.height(scale);
        if((long)w*h>MAX_PIXELS)throw new IllegalArgumentException("map exceeds 67108864 pixels");
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        Map<Integer,int[]> north=Map.of(),south=new HashMap<>();int regionRow=Integer.MIN_VALUE;
        int drawn=0,unreadable=0,newer=0;
        for(Region r:regions){
            if(first(r.x*512,area.x1,scale,w)>=first(r.x*512+512,area.x1,scale,w)
                    ||first(r.z*512,area.z1,scale,h)>=first(r.z*512+513,area.z1,scale,h))continue;
            if(r.z!=regionRow){
                north=regionRow+1==r.z?south:Map.of();south=new HashMap<>();regionRow=r.z;
            }
            int[] edge=view==View.BLOCKS?north.get(r.x):null;
            if(view==View.BLOCKS&&edge==null)edge=heights();
            boolean valid=r.readable;
            Path file=folder.resolve("r."+r.x+"."+r.z+".mca");
            AnvilRegionFile opened=null;
            try{
                if(valid&&Files.size(file)<=2147483648L)opened=AnvilRegionFile.openReadOnly(folder,r.x,r.z);
            }catch(IOException e){valid=false;}
            try(var disk=opened){
                for(int i=0;i<1024;i++){
                    ChunkPos pos=new ChunkPos(r.x*32+(i&31),r.z*32+(i>>5));
                    int x=pos.x()*16,z=pos.z()*16,x0=first(x,area.x1,scale,w),x1=first(x+16,area.x1,scale,w);
                    if(x0>=x1)continue;
                    boolean shows=first(z,area.z1,scale,h)<first(z+16,area.z1,scale,h);
                    boolean adjacent=view==View.BLOCKS&&first(z+16,area.z1,scale,h)<first(z+17,area.z1,scale,h);
                    Cells tile=null;
                    if((shows||adjacent)&&r.present(i)){
                        try{
                            if(disk==null)throw new IOException("region unreadable");
                            var bytes=disk.read(pos);
                            if(bytes.isEmpty())throw new IOException("chunk unavailable");
                            var doc=ChunkNbtDocument.read(bytes.get());
                            Integer source=intValue(doc.tag().children().get("DataVersion"));int version=source==null?-1:source;
                            if(version>VERSION){if(shows)newer++;}
                            else {
                                if(version<VERSION)doc=SavedMapHistory.upgrade(doc,version,dimension);
                                if(!Objects.equals(intValue(doc.tag().children().get("xPos")),pos.x())||
                                        !Objects.equals(intValue(doc.tag().children().get("zPos")),pos.z()))
                                    throw new IOException("chunk position differs from slot");
                                if(finished(doc,version)){tile=cells(doc);if(tile!=null&&shows)drawn++;}
                            }
                        }catch(IOException|RuntimeException e){if(shows)unreadable++;}
                    }
                    for(int px=x0;px<x1;px++){
                        int bx=area.x1+px*scale,lx=bx&15;
                        int prev=edge==null?NOTHING:edge[bx&511];
                        if(tile!=null)for(int lz=0;lz<16;lz++){
                            int dz=z+lz-area.z1;
                            boolean sample=dz>=0&&dz%scale==0&&dz/scale<h;
                            boolean before=edge!=null&&dz+1>=0&&(dz+1)%scale==0&&(dz+1)/scale<h;
                            Top top=sample||before?tile.top(view,lx,lz):null;
                            if(sample&&top!=null){
                                int rgb=top.color;
                                if(edge!=null)rgb=top.depth>0?SavedMapColors.water(rgb,top.depth):
                                        prev==NOTHING?rgb:SavedMapColors.slope(rgb,top.y-prev);
                                pixels[(dz/scale)*w+px]=0xff000000|rgb;
                            }
                            prev=top==null?NOTHING:top.y;
                        }else prev=NOTHING;
                        if(edge!=null)edge[bx&511]=prev;
                    }
                }
            }
            if(edge!=null)south.put(r.x,edge);
        }
        return new Drawn(image,area,drawn,unreadable,newer);
    }
}
