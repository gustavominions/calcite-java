package calcite.game;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldgenRandom;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/** Pinned complete stock state classification and native swept/clip transcript. */
public final class InsideContactGeometryTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ByteArrayOutputStream OUT=new ByteArrayOutputStream();
    private static final List<Aabb> FULL=List.of(new Aabb(0,0,0,1,1,1));
    private static int shaped,shapeBoxes,contacts,bodyHits,centerHits,clips,contactBoxes;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void word(int v){OUT.write(v);OUT.write(v>>>8);OUT.write(v>>>16);OUT.write(v>>>24);}
    private static void f64(double v){long b=Double.doubleToRawLongBits(v);for(int i=0;i<8;i++)OUT.write((int)(b>>>(8*i)));}
    private static void shape(Optional<List<Aabb>> shape){
        if(shape.isEmpty()){word(-1);return;}
        var boxes=shape.orElseThrow();word(boxes.size());shaped++;shapeBoxes+=boxes.size();
        for(var b:boxes)for(double v:new double[]{b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ()})f64(v);
    }
    private static int state(String key){return REG.blockStates().decode(new StringTag(key));}
    private static double someWay(WorldgenRandom.Legacy r){return r.nextDouble()*3.0-1.5;}
    private static void scene(int state,double fall,BlockPos at,Vec3 from,Vec3 delta,float width,float high){
        double half=width/2F;
        var start=new Aabb(from.x()-half,from.y(),from.z()-half,from.x()+half,from.y()+high,from.z()+half);
        var to=new Vec3(from.x()+delta.x(),from.y()+delta.y(),from.z()+delta.z());
        var boxes=InsideContactGeometry.insideShape(state,fall).orElse(FULL);
        boolean hit=InsideContactGeometry.sweptInto(start,delta,boxes,at);
        word(hit?1:0);if(hit)bodyHits++;
        word(boxes.size());contactBoxes+=boxes.size();
        for(var b:boxes){
            boolean center=InsideContactGeometry.centerHits(b,at,from,to);
            word(center?1:0);if(center)centerHits++;
            var p=InsideTraversal.boxClip(b.minX()+at.x(),b.minY()+at.y(),b.minZ()+at.z(),
                    b.maxX()+at.x(),b.maxY()+at.y(),b.maxZ()+at.z(),from,to);
            if(p==null)word(0);else{word(1);clips++;f64(p.x());f64(p.y());f64(p.z());}
        }
        contacts++;
    }
    public static void main(String[] args)throws Exception{
        var states=new ArrayList<Integer>();word(REG.blockStates().size());
        for(int state=0;state<REG.blockStates().size();state++){
            for(double fall:new double[]{0,2.5,Math.nextUp(2.5)})shape(InsideContactGeometry.insideShape(state,fall));
            if(InsideContactGeometry.insideShape(state,3.0).isPresent())states.add(state);
        }
        for(String name:List.of("minecraft:air","minecraft:stone","minecraft:cauldron","minecraft:water"))states.add(state(name));
        word(states.size());
        var random=new WorldgenRandom.Legacy(1785);
        for(int i=0;i<8192;i++){
            int state=states.get(random.nextInt(states.size()));
            double fall=new double[]{0,2.5,3}[random.nextInt(3)];
            int x=new int[]{0,-16,16,-29999984,29999983,12,-12,0}[i%8];
            int y=new int[]{-50,0,319,-2032,2016}[i%5];
            int z=new int[]{0,16,-16,29999983,-29999984,12,-12,0}[i%8];
            var from=new Vec3(x+someWay(random),y+someWay(random),z+someWay(random));
            var delta=new Vec3(someWay(random),someWay(random),someWay(random));
            float width=new float[]{.25F,.98F,2.04F,.0000001F}[random.nextInt(4)];
            float high=new float[]{.25F,1.4F,2.04F,.0000001F}[random.nextInt(4)];
            scene(state,fall,new BlockPos(x,y,z),from,delta,width,high);
        }
        for(String name:List.of("minecraft:water_cauldron","minecraft:powder_snow_cauldron","minecraft:lava_cauldron",
                "minecraft:tripwire","minecraft:end_portal","minecraft:powder_snow")){
            for(double y:new double[]{0,.1875,.25,.375,.75,.9,1}){
                scene(state(name),3,new BlockPos(0,0,0),new Vec3(.5,y,-.25),new Vec3(0,0,1.25),.25F,.25F);
                scene(state(name),3,new BlockPos(0,0,0),new Vec3(.5,y,.5),new Vec3(0,0,0),0,0);
            }
        }
        byte[] raw=OUT.toByteArray();String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        if(args.length==1){
            byte[] expected=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(expected,raw),"native inside contact geometry differs at "+Arrays.mismatch(expected,raw));
        }
        check(REG.blockStates().size()==37840&&shaped==409&&shapeBoxes==682&&contacts==8276
                &&contactBoxes==14204&&bodyHits==1992&&centerHits==540&&clips==423&&raw.length==676816
                &&hash.equals("db4addb886819752ee6b07692ad6bbc2a4327cfb59fed0365380f124df02c07e"),"pinned native geometry transcript");
        System.out.printf("stock inside shapes: %d states x3, %d selected shapes / %d boxes; %d contacts / %d box queries, %d swept hits, %d center hits, %d face clips; %d bytes SHA %s%n",
                REG.blockStates().size(),shaped,shapeBoxes,contacts,contactBoxes,bodyHits,centerHits,clips,raw.length,hash);
    }
}
