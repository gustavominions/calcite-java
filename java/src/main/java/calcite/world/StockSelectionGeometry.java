package calcite.world;

import calcite.game.Aabb;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.InflaterInputStream;

/** Native stock Outlines.state_boxes and MovementStates.interaction_boxes.
 * Block-local, immutable, detached geometry only; no live context or block reads. */
public final class StockSelectionGeometry {
    static final int STATES=37840,SHAPES=866,BOXES=2434;
    static final String SHA256="11d96a110f1e8b4a8a50b81cd18fb20f88b3860abfb0337ba97ca042fd3dd697";
    private static final int MAX_PAYLOAD=256*1024;
    private record Offset(boolean xyz,float horizontal,float vertical) {}
    private final int[] states;
    private final byte[] fluids,interactions;
    private final List<List<Aabb>> shapes;
    private final Offset[] moved;

    private static final List<Aabb> NONE=List.of(),WHOLE=List.of(new Aabb(0,0,0,1,1,1)),
            CAULDRON=List.of(new Aabb(.125,.25,.125,.875,1,.875));
    private static final Aabb HOPPER_INSIDE=new Aabb(.125,.6875,.125,.875,1,.875);
    private static final List<List<Aabb>> INTERACTIONS=List.of(NONE,WHOLE,CAULDRON,List.of(HOPPER_INSIDE),
            List.of(new Aabb(.375,.5,0,.625,.625,.25),HOPPER_INSIDE),
            List.of(new Aabb(.75,.5,.375,1,.625,.625),HOPPER_INSIDE),
            List.of(new Aabb(.375,.5,.75,.625,.625,1),HOPPER_INSIDE),
            List.of(new Aabb(0,.5,.375,.25,.625,.625),HOPPER_INSIDE));

    private StockSelectionGeometry(int[] states,byte[] fluids,List<List<Aabb>> shapes,Offset[] moved,byte[] interactions){
        this.states=states;this.fluids=fluids;this.shapes=shapes;this.moved=moved;this.interactions=interactions;
    }
    private static final class Data { static final StockSelectionGeometry STOCK=load(); }
    public static StockSelectionGeometry stock(){return Data.STOCK;}
    int shapeId(int state){return states[Objects.checkIndex(state,STATES)];}
    int fluid(int state){return fluids[Objects.checkIndex(state,STATES)]&255;}
    List<Aabb> rawShape(int shape){return shapes.get(shape);}

    /** Exact un-clamped block-local outline boxes, displaced only where
     * native moved_states says this state's outline actually moves. */
    public List<Aabb> outline(int state,int x,int z){
        var boxes=rawShape(shapeId(state));var offset=moved[state];
        if(boxes.isEmpty()||offset==null)return boxes;
        long seed=WorldgenRandom.positionSeed(x,0,z);
        double limit=offset.horizontal();
        double dx=Math.clamp(((double)((seed&15)/15f)-.5)*.5,-limit,limit);
        double dz=Math.clamp(((double)(((seed>>8)&15)/15f)-.5)*.5,-limit,limit);
        double dy=offset.xyz()?((double)(((seed>>4)&15)/15f)-1)*offset.vertical():0;
        var parts=new ArrayList<Aabb>(boxes.size());
        for(var box:boxes)parts.add(box.move(dx,dy,dz));
        return List.copyOf(parts);
    }

    /** Native ordered secondary interaction shape, not the collision or outline. */
    public List<Aabb> interaction(int state){return INTERACTIONS.get(interactions[Objects.checkIndex(state,STATES)]);}

    private static StockSelectionGeometry load(){
        try(var file=Objects.requireNonNull(StockSelectionGeometry.class.getResourceAsStream("outline-scene-26.4.1.b64"))){
            byte[] compressed=Base64.getMimeDecoder().decode(file.readNBytes(MAX_PAYLOAD+1));
            byte[] raw;
            try(var in=new InflaterInputStream(new ByteArrayInputStream(compressed))){raw=in.readNBytes(MAX_PAYLOAD+1);}
            if(raw.length>MAX_PAYLOAD||!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(SHA256))
                throw new IOException("stock selection geometry digest differs");
            var in=new DataInputStream(new ByteArrayInputStream(raw));
            if(in.readInt()!=0x53434e32||in.readInt()!=STATES||in.readInt()!=SHAPES)throw new IOException("outline table schema");
            var states=new int[STATES];var starts=new int[SHAPES+1];
            for(int i=0;i<states.length;i++){states[i]=in.readUnsignedShort();if(states[i]>=SHAPES)throw new IOException("shape index");}
            byte[] fluids=in.readNBytes(STATES);
            for(int i=0;i<starts.length;i++){starts[i]=in.readUnsignedShort();if(i>0&&starts[i]<starts[i-1])throw new IOException("shape starts");}
            if(fluids.length!=STATES||starts[0]!=0||starts[SHAPES]!=BOXES)throw new IOException("outline box count");
            var shapes=new ArrayList<List<Aabb>>(SHAPES);
            for(int i=0;i<SHAPES;i++){
                var list=new ArrayList<Aabb>(starts[i+1]-starts[i]);
                for(int k=starts[i];k<starts[i+1];k++){
                    double x0=in.readDouble(),y0=in.readDouble(),z0=in.readDouble(),x1=in.readDouble(),y1=in.readDouble(),z1=in.readDouble();
                    if(!Double.isFinite(x0)||!Double.isFinite(y0)||!Double.isFinite(z0)||!Double.isFinite(x1)||!Double.isFinite(y1)||!Double.isFinite(z1)
                            ||x0>x1||y0>y1||z0>z1)throw new IOException("invalid raw outline box");
                    list.add(new Aabb(x0,y0,z0,x1,y1,z1));
                }
                shapes.add(List.copyOf(list));
            }
            int count=in.readUnsignedShort();if(count!=110)throw new IOException("moved outline count");
            int[] movedStates=new int[count];
            for(int i=0;i<count;i++){
                movedStates[i]=in.readUnsignedShort();
                if(movedStates[i]>=STATES||i>0&&movedStates[i]<=movedStates[i-1])throw new IOException("moved outline index");
            }
            var registry=VanillaWorldRegistries.v26_4_1();
            if(registry.blockStates().size()!=STATES)throw new IOException("stock registry count");
            var offsets=new Offset[registry.blockTypeCount()];
            int profiles=in.readUnsignedShort();if(profiles!=39)throw new IOException("offset profile count");
            for(int i=0;i<profiles;i++){
                int block=in.readUnsignedShort(),xyz=in.readUnsignedByte();float horizontal=in.readFloat(),vertical=in.readFloat();
                if(block>=offsets.length||offsets[block]!=null||xyz>1||!Float.isFinite(horizontal)||!Float.isFinite(vertical)||horizontal<0||vertical<0)
                    throw new IOException("invalid offset profile");
                offsets[block]=new Offset(xyz!=0,horizontal,vertical);
            }
            if(in.read()!=-1)throw new IOException("trailing selection geometry");
            var moved=new Offset[STATES];
            for(int state:movedStates){
                var offset=offsets[registry.blockType(state)];
                if(offset==null)throw new IOException("moved outline has no native offset profile");
                moved[state]=offset;
            }
            return new StockSelectionGeometry(states,fluids,List.copyOf(shapes),moved,interactionKinds(registry));
        }catch(IOException|NoSuchAlgorithmException invalid){throw new ExceptionInInitializerError(invalid);}
    }

    /** Native interaction_shapes asks each block's class once, then the
     * stock hopper's own typed facing digit for each of its states. */
    private static byte[] interactionKinds(VanillaWorldRegistries registry)throws IOException{
        var out=new byte[STATES];
        for(int type=0;type<registry.blockTypeCount();type++){
            var block=registry.definitionAt(type);
            int from=block.first(),end=type+1==registry.blockTypeCount()?STATES:registry.definitionAt(type+1).first();
            int kind=switch(block.name()){
                case "minecraft:composter","minecraft:scaffolding" -> 1;
                case "minecraft:cauldron","minecraft:water_cauldron","minecraft:lava_cauldron","minecraft:powder_snow_cauldron" -> 2;
                case "minecraft:hopper" -> 3;
                default -> 0;
            };
            if(kind==0)continue;
            if(kind!=3){Arrays.fill(out,from,end,(byte)kind);continue;}
            int stride=1;boolean found=false;
            for(int i=block.props().length-1;i>=0;i--){
                var prop=block.props()[i];
                if(prop.name().equals("facing")){
                    found=true;
                    for(int s=from;s<end;s++)out[s]=(byte)switch(prop.options()[(s-from)/stride%prop.options().length]){
                        case "down" -> 3;case "north" -> 4;case "east" -> 5;case "south" -> 6;case "west" -> 7;
                        default -> throw new IOException("unknown stock hopper facing");
                    };
                    break;
                }
                stride*=prop.options().length;
            }
            if(!found)throw new IOException("missing stock hopper facing");
        }
        return out;
    }
}
