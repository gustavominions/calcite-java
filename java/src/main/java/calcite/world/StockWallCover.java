package calcite.world;

import calcite.game.MovementShapeCatalog;
import calcite.world.FeatureRegion.Pos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** The bottom face regions a stock block covers above a wall. */
final class StockWallCover {
    private static final int[][] AREAS={{7,7,9,9},{7,0,9,9},{7,7,16,9},{7,7,9,16},{0,7,9,9}};
    private static final double EDGE=1e-7;
    private StockWallCover() {}

    static int mask(FeatureFacts facts,int state,Pos pos) {
        String block=FeatureFacts.block(state);
        if(block.equals("minecraft:honey_block")) return 31; // full outline, inset collision
        if(block.equals("minecraft:bamboo")||block.equals("minecraft:pointed_dripstone")
                ||block.equals("minecraft:sulfur_spike")) {
            double limit=block.equals("minecraft:bamboo")?.25:.125;
            long seed=WorldgenRandom.positionSeed(pos.x(),0,pos.z());
            return shiftedMask(state,offset(seed,limit),offset(seed>>8,limit));
        }
        int override=Byte.toUnsignedInt(Table.DATA[state]);
        return override==255?(facts.collisionFace(state,0)?31:0):override;
    }

    private static double offset(long seed,double limit) {
        return Math.clamp(((seed&15)/15f-.5d)*.5d,-limit,limit);
    }

    private record Rect(double x0,double z0,double x1,double z1) {}

    private static int shiftedMask(int state,double dx,double dz) {
        var rectangles=new ArrayList<Rect>();
        for(var box:Geometry.DATA.byState(state).boxes())
            if(box.minY()<=EDGE&&box.maxY()>EDGE)
                rectangles.add(new Rect(box.minX()+dx,box.minZ()+dz,box.maxX()+dx,box.maxZ()+dz));
        if(rectangles.isEmpty()) return 0;
        int mask=0;
        for(int i=0;i<AREAS.length;i++) {
            int[] area=AREAS[i];
            if(covers(rectangles,area[0]/16d,area[1]/16d,area[2]/16d,area[3]/16d)) mask|=1<<i;
        }
        return mask;
    }

    private static boolean covers(List<Rect> rectangles,double x0,double z0,double x1,double z1) {
        var xs=new ArrayList<>(List.of(x0,x1));var zs=new ArrayList<>(List.of(z0,z1));
        for(var rect:rectangles) {
            addInterior(xs,rect.x0,x0,x1);addInterior(xs,rect.x1,x0,x1);
            addInterior(zs,rect.z0,z0,z1);addInterior(zs,rect.z1,z0,z1);
        }
        var x=merged(xs);var z=merged(zs);
        for(int i=1;i<x.size();i++) for(int j=1;j<z.size();j++) {
            double mx=(x.get(i-1)+x.get(i))*.5,mz=(z.get(j-1)+z.get(j))*.5;
            boolean covered=false;
            for(var rect:rectangles) if(rect.x0<mx&&mx<rect.x1&&rect.z0<mz&&mz<rect.z1) {
                covered=true;
                break;
            }
            if(!covered) return false;
        }
        return true;
    }

    private static void addInterior(List<Double> values,double value,double min,double max) {
        if(value>min&&value<max) values.add(value);
    }

    private static List<Double> merged(List<Double> values) {
        values.sort(Double::compare);
        var result=new ArrayList<Double>();
        for(double v:values) if(result.isEmpty()||result.getLast()<v-EDGE) result.add(v);
        return result;
    }

    private static final class Table {
        static final byte[] DATA=load();
        private static byte[] load() {
            int count=VanillaWorldRegistries.v26_4_1().blockStates().size();
            try(var file=StockWallCover.class.getResourceAsStream("wall-cover-26.4.1.bin.gz")) {
                if(file==null) throw new IOException("missing stock wall coverage");
                try(var gzip=new GZIPInputStream(file)) {
                    byte[] bytes=gzip.readNBytes(count+1);
                    if(bytes.length!=count) throw new IOException("wrong stock wall coverage size");
                    for(byte mask:bytes) if(mask!=-1&&(mask<0||mask>31)) throw new IOException("invalid wall coverage mask");
                    return bytes;
                }
            } catch(IOException error) { throw new ExceptionInInitializerError(error); }
        }
    }

    private static final class Geometry {
        static final MovementShapeCatalog DATA=load();
        private static MovementShapeCatalog load() {
            try { return MovementShapeCatalog.builtin(); }
            catch(IOException error) { throw new ExceptionInInitializerError(error); }
        }
    }
}
