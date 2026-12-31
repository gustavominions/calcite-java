package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

/** Detached native ArmorStand own saved fields, no live stand or action.
 * The original physical row (including equipment/attributes) remains authoritative. */
public final class StockArmorStandPayload {
    private static final String[] NAMES={"Head","Body","LeftArm","RightArm","LeftLeg","RightLeg"};
    private static final float[] DEFAULT={0,0,0,0,0,0,-10,0,-10,-15,0,10,-1,0,-1,1,0,1};
    private static final int SMALL=1,ARMS=4,NO_BASE=8,MARKER=16;
    /** Initial native neutral dimensions only, not a collision or live-body receipt. */
    public record Geometry(float width,float height,float eyes){}
    private final int row,flags;
    private final boolean noPhysics;
    private final float[] pose;
    private final Geometry geometry;
    private final CompoundTag own;
    private StockArmorStandPayload(int row,int flags,boolean noPhysics,float[] pose,Geometry geometry,CompoundTag own){
        this.row=row;this.flags=flags;this.noPhysics=noPhysics;this.pose=pose;this.geometry=geometry;this.own=own;
    }
    /** Original physical row ordinal, not runtime entity ID. */
    public int row(){return row;}
    public int flags(){return flags;}
    /** Initial native saved-data property, not authorization for a move. */
    public boolean noPhysics(){return noPhysics;}
    /** Empty for an unproved saved scale modifier history. */
    public Optional<Geometry> geometry(){return Optional.ofNullable(geometry);}
    /** Canonical native own subpayload only. DisabledSlots is inert saved data. */
    public CompoundTag savedOwn(){return own;}
    float[] poseWords(){return pose.clone();}
    static StockArmorStandPayload read(int row,CompoundTag raw){
        var m=raw.children();if(!(m.get("id") instanceof StringTag id)||!id.value().equals("minecraft:armor_stand"))return null;
        boolean invisible=flag(m.get("Invisible")),small=flag(m.get("Small")),arms=flag(m.get("ShowArms"));
        boolean noBase=flag(m.get("NoBasePlate")),marker=flag(m.get("Marker"));
        int flags=(small?SMALL:0)|(arms?ARMS:0)|(noBase?NO_BASE:0)|(marker?MARKER:0);
        boolean noPhysics=marker||flag(m.get("NoGravity"));
        float[] pose=poses(m.get("Pose"));
        var saved=new HashMap<String,Tag>();saved.put("Invisible",tag(invisible));saved.put("Small",tag(small));saved.put("ShowArms",tag(arms));
        saved.put("DisabledSlots",new IntTag(integer(m.get("DisabledSlots"),0)));saved.put("NoBasePlate",tag(noBase));
        if(marker)saved.put("Marker",tag(true));
        var p=new HashMap<String,Tag>();
        for(int i=0;i<NAMES.length;i++){
            int k=i*3;float x=pose[k],y=pose[k+1],z=pose[k+2];
            // Native EntityData.is_default compares raw rotation words.
            // A negative full-turn remainder is not the +0 default,
            // while its actual saved FloatTag writes canonical +0.
            if(Float.floatToRawIntBits(x)!=Float.floatToRawIntBits(DEFAULT[k])
                    ||Float.floatToRawIntBits(y)!=Float.floatToRawIntBits(DEFAULT[k+1])
                    ||Float.floatToRawIntBits(z)!=Float.floatToRawIntBits(DEFAULT[k+2]))
                p.put(NAMES[i],new ListTag(5,List.of(floating(x),floating(y),floating(z))));
        }
        saved.put("Pose",new CompoundTag(p));
        Geometry geometry=null;
        if(marker)geometry=new Geometry(0F,0F,0F);
        else{
            Float scale=plainScale(m.get("attributes"));
            if(scale!=null)geometry=small?new Geometry(.5F*.5F*scale,1.975F*.5F*scale,.9875F*scale)
                    :new Geometry(.5F*scale,1.975F*scale,1.7775F*scale);
        }
        return new StockArmorStandPayload(row,flags,noPhysics,pose,geometry,new CompoundTag(saved));
    }
    /** ArmorStandPose.CODEC: each missing limb defaults; one present limb
     * with fewer than three actual numbers rejects the entire set. Native
     * Tag.floats skips nonnumeric list members rather than the separate
     * display transform's all-elements-valid FLOAT.listOf rule. */
    private static float[] poses(Tag t){
        float[] out=DEFAULT.clone();if(!(t instanceof CompoundTag c))return out;
        for(int i=0;i<NAMES.length;i++){
            Tag raw=c.children().get(NAMES[i]);if(raw==null)continue;
            var prefix=rotationNumbers(raw);if(prefix==null)return DEFAULT.clone();
            for(int k=0;k<3;k++)out[i*3+k]=Float.isFinite(prefix[k])?prefix[k]%360F:0F;
        }
        return out;
    }
    private static float[] rotationNumbers(Tag t){
        var out=new float[3];
        if(t instanceof ListTag l){
            int n=0;
            for(int i=0;i<l.elements().size();i++){
                Number value=ChunkSidecarNbt.number(ChunkSidecarNbt.item(l,i));if(value==null)continue;
                float f=value.floatValue();out[n++]=f==0F?0F:f;if(n==3)return out;
            }
            return null;
        }
        if(t instanceof ByteArrayTag a){if(a.length()<3)return null;for(int i=0;i<3;i++)out[i]=a.get(i);}
        else if(t instanceof IntArrayTag a){if(a.length()<3)return null;for(int i=0;i<3;i++)out[i]=a.get(i);}
        else if(t instanceof LongArrayTag a){if(a.length()<3)return null;for(int i=0;i<3;i++)out[i]=a.get(i);}
        else return null;
        return out;
    }
    /** Native known plain initial scale base and clamp only. The original
     * scale attributes stay opaque; never infer any modifier history or
     * use it for equipment, effects or runtime body authority. */
    private static Float plainScale(Tag raw){
        double base=1D;
        if(raw!=null){
            if(!(raw instanceof ListTag rows))return null;
            for(int i=0;i<rows.elements().size();i++){
                if(!(ChunkSidecarNbt.item(rows,i) instanceof CompoundTag c)||!(c.children().get("id") instanceof StringTag id))continue;
                if(!id.value().equals("scale")&&!id.value().equals(":scale")&&!id.value().equals("minecraft:scale"))continue;
                Tag b=c.children().get("base");Number n=ChunkSidecarNbt.number(b);
                if(b!=null&&n==null)continue; // native skips malformed base entries
                Tag modifiers=c.children().get("modifiers");
                if(modifiers!=null&&(!(modifiers instanceof ListTag l)||!l.elements().isEmpty()))return null;
                base=n==null?0D:n.doubleValue();
            }
        }
        return (float)(Double.isNaN(base)||base<.0625D?.0625D:Math.min(base,16D));
    }
    private static FloatTag floating(float v){return new FloatTag(v==0F?0F:v);}
    private static ByteTag tag(boolean b){return new ByteTag((byte)(b?1:0));}
    private static boolean flag(Tag t){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return false;
        if(t instanceof FloatTag||t instanceof DoubleTag)return Math.clamp((int)Math.floor(n.doubleValue()),-128,127)!=0;
        return n.byteValue()!=0;
    }
    private static int integer(Tag t,int fallback){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return fallback;
        if(t instanceof FloatTag||t instanceof DoubleTag)return (int)Math.floor(n.doubleValue());
        return n.intValue();
    }
}
