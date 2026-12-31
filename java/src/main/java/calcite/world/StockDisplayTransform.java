package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;

// Port of Calx world.display::transformation_of and math.joml (CAL-484/515).
// JOML is MIT licensed, Copyright (c) 2015-2024 Richard Greenlees, Kai Burjack.
// Calculations intentionally retain the native separate float products and sums.
final class StockDisplayTransform {
    record Vec(float x,float y,float z){}
    record Quat(float x,float y,float z,float w){
        static Quat identity(){return new Quat(0,0,0,1);}
        static Quat normalized(float x,float y,float z,float w){
            float inv=1F/sqrt(x*x+(y*y+(z*z+w*w)));
            return new Quat(x*inv,y*inv,z*inv,w*inv);
        }
        static Quat axis(float angle,float x,float y,float z){
            float turned=angle<0F?6.2831855F+angle%6.2831855F:angle;
            float a=turned%6.2831855F,s=sin(a*.5F),c=cosFromSin(s,a*.5F);
            return new Quat(x*s,y*s,z*s,c);
        }
        Quat normalized(){return normalized(x,y,z,w);}
        Quat conjugate(){return new Quat(-x,-y,-z,w);}
        Quat times(Quat q){
            return new Quat(w*q.x+(x*q.w+(y*q.z+-z*q.y)),
                    w*q.y+(-x*q.z+(y*q.w+z*q.x)),
                    w*q.z+(x*q.y+(-y*q.x+z*q.w)),
                    w*q.w+(-x*q.x+(-y*q.y+-z*q.z)));
        }
    }
    record Parts(Vec translation,Quat left,Vec scale,Quat right){
        static Parts identity(){return new Parts(new Vec(0,0,0),Quat.identity(),new Vec(1,1,1),Quat.identity());}
        float[] words(){return new float[]{translation.x,translation.y,translation.z,left.x,left.y,left.z,left.w,
                scale.x,scale.y,scale.z,right.x,right.y,right.z,right.w};}
        CompoundTag saved(){
            var m=new HashMap<String,Tag>();m.put("translation",floats(translation.x,translation.y,translation.z));
            m.put("left_rotation",floats(left.x,left.y,left.z,left.w));m.put("scale",floats(scale.x,scale.y,scale.z));
            m.put("right_rotation",floats(right.x,right.y,right.z,right.w));return new CompoundTag(m);
        }
    }
    private StockDisplayTransform(){}
    private static float sqrt(float v){return (float)StrictMath.sqrt(v);}
    private static float sin(float v){return (float)StrictMath.sin(v);}
    private static float cosFromSin(float s,float angle){
        float c=sqrt(1F-s*s),a=angle+1.5707964F;
        int turns=(int)(a/6.2831855F);
        float b=a-(float)turns*6.2831855F;
        if(b<0F)b=6.2831855F+b;
        return b>=3.1415927F?-c:c;
    }
    // Native FloatTag.valueOf / Tag.write_unnamed canonicalizes a zero
    // or NaN in the saved NBT, not the retained transform calculation.
    static FloatTag savedFloat(float v){return new FloatTag(v==0F?0F:Float.isNaN(v)?Float.NaN:v);}
    private static ListTag floats(float... values){
        var out=new ArrayList<Tag>(values.length);for(float v:values)out.add(savedFloat(v));return new ListTag(5,out);
    }
    static Float numberFloat(Tag t){
        float value;
        if(t instanceof ByteTag n)value=n.value();else if(t instanceof ShortTag n)value=n.value();
        else if(t instanceof IntTag n)value=n.value();else if(t instanceof LongTag n)value=n.value();
        else if(t instanceof FloatTag n)value=n.value();else if(t instanceof DoubleTag n)value=(float)n.value();else return null;
        return value==0F?0F:value;
    }
    /** Validate every element of a native FLOAT.listOf, but retain only
     * the requested prefix as Util.fixedSize does. Do not materialize the
     * suffix of a bounded physical array or a heterogeneous wrapped list. */
    private static float[] prefix(Tag t,int count){
        var out=new float[count];
        if(t instanceof ListTag list){
            if(list.elements().size()<count)return null;
            for(int i=0;i<list.elements().size();i++){
                Float value=numberFloat(ChunkSidecarNbt.item(list,i));if(value==null)return null;
                if(i<count)out[i]=value;
            }
        }else if(t instanceof ByteArrayTag a){if(a.length()<count)return null;for(int i=0;i<count;i++)out[i]=a.get(i);}
        else if(t instanceof IntArrayTag a){if(a.length()<count)return null;for(int i=0;i<count;i++)out[i]=a.get(i);}
        else if(t instanceof LongArrayTag a){if(a.length()<count)return null;for(int i=0;i<count;i++)out[i]=a.get(i);}
        else return null;
        return out;
    }
    private static Vec vec(Tag t){float[] a=prefix(t,3);return a==null?null:new Vec(a[0],a[1],a[2]);}
    private static Quat quat(Tag t){
        if(t instanceof CompoundTag c){
            Float a=numberFloat(c.children().get("angle"));var v=vec(c.children().get("axis"));
            return a==null||v==null?null:Quat.axis(a,v.x,v.y,v.z);
        }
        float[] a=prefix(t,4);return a==null?null:Quat.normalized(a[0],a[1],a[2],a[3]);
    }
    static Parts read(Tag t){
        if(t instanceof CompoundTag c){
            var m=c.children();var tr=vec(m.get("translation"));var left=quat(m.get("left_rotation"));
            var sc=vec(m.get("scale"));var right=quat(m.get("right_rotation"));
            return tr==null||left==null||sc==null||right==null?Parts.identity():new Parts(tr,left,sc,right);
        }
        float[] a=prefix(t,16);return a==null?Parts.identity():svd(a);
    }
    /** Native Matrix3f fields by column then row (mCR). */
    private record Mat(float m00,float m01,float m02,float m10,float m11,float m12,float m20,float m21,float m22){
        Mat transpose(){return new Mat(m00,m10,m20,m01,m11,m21,m02,m12,m22);}
        Mat times(Mat r){return new Mat(
                m00*r.m00+(m10*r.m01+m20*r.m02),
                m01*r.m00+(m11*r.m01+m21*r.m02),
                m02*r.m00+(m12*r.m01+m22*r.m02),
                m00*r.m10+(m10*r.m11+m20*r.m12),
                m01*r.m10+(m11*r.m11+m21*r.m12),
                m02*r.m10+(m12*r.m11+m22*r.m12),
                m00*r.m20+(m10*r.m21+m20*r.m22),
                m01*r.m20+(m11*r.m21+m21*r.m22),
                m02*r.m20+(m12*r.m21+m22*r.m22));}
        Mat scaled(float s){return new Mat(m00*s,m01*s,m02*s,m10*s,m11*s,m12*s,m20*s,m21*s,m22*s);}
        Mat rotated(Quat q){
            float w2=q.w*q.w,x2=q.x*q.x,y2=q.y*q.y,z2=q.z*q.z;
            float zw=q.z*q.w,dzw=zw+zw,xy=q.x*q.y,dxy=xy+xy,xz=q.x*q.z,dxz=xz+xz;
            float yw=q.y*q.w,dyw=yw+yw,yz=q.y*q.z,dyz=yz+yz,xw=q.x*q.w,dxw=xw+xw;
            float r00=w2+x2-z2-y2,r01=dxy+dzw,r02=dxz-dyw;
            float r10=dxy-dzw,r11=y2-z2+w2-x2,r12=dyz+dxw;
            float r20=dyw+dxz,r21=dyz-dxw,r22=z2-y2-x2+w2;
            return new Mat(m00*r00+m10*r01+m20*r02,m01*r00+m11*r01+m21*r02,m02*r00+m12*r01+m22*r02,
                    m00*r10+m10*r11+m20*r12,m01*r10+m11*r11+m21*r12,m02*r10+m12*r11+m22*r12,
                    m00*r20+m10*r21+m20*r22,m01*r20+m11*r21+m21*r22,m02*r20+m12*r21+m22*r22);
        }
    }
    private record Givens(float s,float c){
        static Givens unnormalized(float s,float c){float w=1F/sqrt(s*s+c*c);return new Givens(w*s,w*c);}
        static Givens ofAngle(float angle){float s=sin(angle/2F);return new Givens(s,cosFromSin(s,angle/2F));}
        Givens inverse(){return new Givens(-s,c);}
        float cosine(){return c*c-s*s;}
        float sine(){return 2F*s*c;}
        Quat quatX(){return new Quat(s,0,0,c);}Quat quatY(){return new Quat(0,s,0,c);}Quat quatZ(){return new Quat(0,0,s,c);}
        Mat matX(){float c=cosine(),s=sine();return new Mat(1,0,0,0,c,s,0,-s,c);}
        Mat matY(){float c=cosine(),s=sine();return new Mat(c,0,-s,0,1,0,s,0,c);}
        Mat matZ(){float c=cosine(),s=sine();return new Mat(c,s,0,-s,c,0,0,0,1);}
    }
    private static Givens approx(float a11,float a12,float a22){
        float g=3F+2F*sqrt(2F),ch=2F*(a11-a22),sh=a12;
        return g*sh*sh<ch*ch?Givens.unnormalized(sh,ch):Givens.ofAngle((float)(Math.PI/4D));
    }
    private static Givens qr(float a1,float a2){
        float p=(float)StrictMath.hypot(a1,a2),sh=p>1e-6F?a2:0F,ch=Math.abs(a1)+(p>1e-6F?p:1e-6F);
        if(a1<0F){float f=sh;sh=ch;ch=f;}
        return Givens.unnormalized(sh,ch);
    }
    private record Jacobi(Mat a,Quat q){}
    private static Jacobi jacobi(Mat a,Quat q){
        if(a.m01*a.m01+a.m10*a.m10>1e-6F){
            var p=approx(a.m00,.5F*(a.m01+a.m10),a.m11);q=q.times(p.quatZ());var t=p.matZ();a=t.transpose().times(a.times(t));
        }
        if(a.m02*a.m02+a.m20*a.m20>1e-6F){
            var p=approx(a.m00,.5F*(a.m02+a.m20),a.m22).inverse();q=q.times(p.quatY());var t=p.matY();a=t.transpose().times(a.times(t));
        }
        if(a.m12*a.m12+a.m21*a.m21>1e-6F){
            var p=approx(a.m11,.5F*(a.m12+a.m21),a.m22);q=q.times(p.quatX());var t=p.matX();a=t.transpose().times(a.times(t));
        }
        return new Jacobi(a,q);
    }
    /** Matrix4f row-major read; the actual five native Jacobi sweeps then
     * three QR rotations. No polar decomposition or FMA substitution. */
    private static Parts svd(float[] r){
        float factor=1F/r[15];
        var input=new Mat(r[0],r[4],r[8],r[1],r[5],r[9],r[2],r[6],r[10]).scaled(factor);
        var tr=new Vec(r[3]*factor,r[7]*factor,r[11]*factor);
        var scratch=input.transpose().times(input);var v=Quat.identity();
        for(int i=0;i<5;i++){var j=jacobi(scratch,v);scratch=j.a;v=j.q;}
        v=v.normalized();boolean zero0=(double)scratch.m00<1e-6,zero1=(double)scratch.m11<1e-6;
        var u012s=input.rotated(v);var u=Quat.identity();
        var p=zero0?qr(u012s.m11,-u012s.m10):qr(u012s.m00,u012s.m01);u=u.times(p.quatZ());
        var u12s=p.matZ().transpose().times(u012s);
        p=(zero0?qr(u12s.m22,-u12s.m20):qr(u12s.m00,u12s.m02)).inverse();u=u.times(p.quatY());
        var u2s=p.matY().transpose().times(u12s);
        p=zero1?qr(u2s.m22,-u2s.m21):qr(u2s.m11,u2s.m12);u=u.times(p.quatX());
        var sm=p.matX().transpose().times(u2s);
        return new Parts(tr,u,new Vec(sm.m00,sm.m11,sm.m22),v.conjugate());
    }
}
