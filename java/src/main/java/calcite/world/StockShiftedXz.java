package calcite.world;

import java.util.List;

import static calcite.world.ClimateRouter.list;

/** ShiftedXz's raw-coordinate point memo and Y-independent volume column, scoped to a router epoch. */
final class StockShiftedXz {
    interface Noise { float get(double x,double z); }
    interface Offsets { float get(int node,int x,int y,int z); }

    static final class Cell {
        int generation,columnGeneration,columnX,columnZ;
        long xBits,zBits;
        float value,columnValue;
        boolean sampled,column;
    }

    private final int sx,sz;
    private final double scale;
    private final Noise noise;

    private StockShiftedXz(int sx,int sz,double scale,Noise noise) {
        this.sx=sx; this.sz=sz; this.scale=scale; this.noise=noise;
    }

    static StockShiftedXz compile(List<?> nodes,int sx,int sy,int sz,double xz,double ys,Noise noise) {
        var shiftY=list(nodes.get(sy));
        if(Double.doubleToRawLongBits(ys)!=0 || !shiftY.getFirst().equals("v") ||
                Float.floatToRawIntBits(((Number)shiftY.get(1)).floatValue())!=0 ||
                !horizontal(list(nodes.get(sx))) || !horizontal(list(nodes.get(sz)))) return null;
        return new StockShiftedXz(sx,sz,xz,noise);
    }

    private static boolean horizontal(List<?> node) {
        return switch((String)node.getFirst()) { case "a","b","v" -> true; default -> false; };
    }

    float sample(Cell cell,int epoch,boolean volume,Offsets offsets,int x,int y,int z) {
        if(volume && cell.column && cell.columnGeneration==epoch && cell.columnX==x && cell.columnZ==z)
            return cell.columnValue;
        double wx=x*scale+offsets.get(sx,x,y,z), wz=z*scale+offsets.get(sz,x,y,z);
        long xb=Double.doubleToRawLongBits(wx),zb=Double.doubleToRawLongBits(wz);
        if(!cell.sampled || cell.generation!=epoch || cell.xBits!=xb || cell.zBits!=zb) {
            cell.value=noise.get(wx,wz); cell.generation=epoch;
            cell.xBits=xb; cell.zBits=zb; cell.sampled=true;
        }
        if(volume) {
            cell.columnX=x; cell.columnZ=z; cell.columnGeneration=epoch;
            cell.columnValue=cell.value; cell.column=true;
        }
        return cell.value;
    }
}
