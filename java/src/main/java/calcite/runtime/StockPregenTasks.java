package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Resumes a locally persisted native pregen task through its actual level's FULL owner.
 * Only a durable contiguous prefix is checkpointed; later ready chunks cannot skip a hole. */
final class StockPregenTasks {
    private static final int MAX_AREA = 1 << 18, WINDOW = 8, STARTS = 4;
    private final SavedWorldStart.StockPregenSave save;
    private final List<Task> tasks = new ArrayList<>();

    record Selection(String shape,String pattern,double x,double z,double rx,double rz) {
        List<ChunkPos> walk() throws IOException {
            double radiusX=Math.max(0,rx),radiusZ=Math.max(0,shape.equals("rectangle")||shape.equals("ellipse")?rz:rx);
            if(!Double.isFinite(x)||!Double.isFinite(z)||!Double.isFinite(rx)||!Double.isFinite(rz)
                ||Math.abs(x)+radiusX>=29_999_984||Math.abs(z)+radiusZ>=29_999_984)
                throw new IOException("unsupported pregen bounds");
            int minX=(int)Math.ceil((x-radiusX-8)/16),maxX=(int)Math.floor((x+radiusX-8)/16);
            int minZ=(int)Math.ceil((z-radiusZ-8)/16),maxZ=(int)Math.floor((z+radiusZ-8)/16);
            if(maxX<minX||maxZ<minZ)return List.of();
            if((long)(maxX-minX+1)*(maxZ-minZ+1)>MAX_AREA)throw new IOException("pregen area exceeds stock task bound");
            int points=switch(shape){case "triangle"->3;case "pentagon"->5;case "hexagon"->6;case "star"->10;
                case "square","rectangle","circle","ellipse","diamond"->0;default->throw new IOException("unknown pregen shape");};
            double[] px=new double[points],pz=new double[points];
            for(int i=0;i<points;i++){double r=shape.equals("star")&&i%2!=0?radiusX*0.3819660112501051:radiusX;
                double a=6.283185307179586*i/points;px[i]=r*Math.sin(a);pz[i]=-r*Math.cos(a);}
            ArrayList<ChunkPos> out=new ArrayList<>();
            for(int zz=minZ;zz<=maxZ;zz++)for(int xx=minX;xx<=maxX;xx++){
                double dx=16d*xx+8-x,dz=16d*zz+8-z;
                boolean inside=switch(shape){
                    case "square","rectangle"->Math.abs(dx)<=radiusX&&Math.abs(dz)<=radiusZ;
                    case "circle"->dx*dx+dz*dz<=radiusX*radiusX;
                    case "ellipse"->radiusX>0&&radiusZ>0&&(dx/radiusX)*(dx/radiusX)+(dz/radiusZ)*(dz/radiusZ)<=1;
                    case "diamond"->Math.abs(dx)+Math.abs(dz)<=radiusX;
                    default->polygon(px,pz,dx,dz);
                };if(inside)out.add(new ChunkPos(xx,zz));
            }
            int cx=(int)Math.floor(x/16),cz=(int)Math.floor(z/16);
            switch(pattern){
                case "loop"->{}
                case "region"->out.sort(Comparator.comparingInt(ChunkPos::regionZ).thenComparingInt(ChunkPos::regionX)
                    .thenComparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x));
                case "concentric"->out.sort(Comparator.comparingLong(p->rank(p.x()-cx,p.z()-cz,false)));
                case "spiral"->out.sort(Comparator.comparingLong(p->rank(p.x()-cx,p.z()-cz,true)));
                default->throw new IOException("unknown pregen pattern");
            }
            return List.copyOf(out);
        }
        private static boolean polygon(double[] x,double[] z,double dx,double dz){
            boolean inside=false;int j=x.length-1;
            for(int i=0;i<x.length;j=i++)if((z[i]>dz)!=(z[j]>dz)&&dx<(x[j]-x[i])*(dz-z[i])/(z[j]-z[i])+x[i])inside=!inside;
            return inside;
        }
        private static long rank(int x,int z,boolean spiral){
            int r=Math.max(Math.abs(x),Math.abs(z));if(r==0)return 0;
            long base=(2L*r-1)*(2L*r-1);
            if(!spiral){
                int n=z==-r&&x<r?x+r:x==r&&z<r?2*r+z+r:z==r&&x>-r?4*r+r-x:6*r+r-z;
                return base+n;
            }
            // East from the previous north-east corner, then south, west, north, east.
            int n=x==r&&z>-r?z+r-1:z==r?2*r+r-x-1:x==-r?4*r+r-z-1:6*r+x+r-1;
            // corners belong to the incoming edge, not the following edge.
            if(z==r&&x!=r)n=2*r+(r-1-x);
            if(x==-r&&z!=r)n=4*r+(r-1-z);
            if(z==-r&&x!=-r)n=6*r+(x+r-1);
            return base+n;
        }
    }
    private static final class Task {
        final CompoundTag original;final String dimension;final TicketedStockLevel level;
        final List<ChunkPos> walk;final boolean paused;
        int passed,next;long spent,last=-1;
        final LinkedHashMap<Integer,Boolean> held=new LinkedHashMap<>();
        Task(CompoundTag row,Map<String,TicketedStockLevel> levels)throws IOException{
            original=row;dimension=text(row,"dimension");level=levels.get(dimension);
            if(level==null)throw new IOException("unknown pregen dimension");
            walk=new Selection(text(row,"shape"),text(row,"pattern"),num(row,"center_x",0),num(row,"center_z",0),
                    num(row,"radius",500),num(row,"radius_z",500)).walk();
            passed=next=(int)Math.min(walk.size(),Math.max(0,integer(row,"passed",0)));
            spent=Math.max(0,integer(row,"spent",0));paused=integer(row,"paused",0)!=0;
        }
        CompoundTag row(){
            var next=new LinkedHashMap<>(original.children());next.put("passed",new LongTag(passed));next.put("spent",new LongTag(spent));return new CompoundTag(next);
        }
        boolean step(long now,boolean giveWay)throws IOException{
            if(!paused&&last>=0&&now>last)spent=Math.addExact(spent,now-last);last=now;
            int before=passed;
            for(var entry:held.entrySet())if(!entry.getValue()&&level.fullResident(walk.get(entry.getKey()))){
                // FULL publication follows all physical body/light saves. These are non-journal
                // immediate-sync stock levels; no descriptor may outrun their durable records.
                if(!level.unholdPregen(walk.get(entry.getKey())))throw new IOException("lost PREGEN hold");
                entry.setValue(true);
            }
            while(Boolean.TRUE.equals(held.get(passed)))held.remove(passed++);
            if(!paused&&!giveWay){
                for(int starts=0;starts<STARTS&&held.size()<WINDOW&&next<walk.size();starts++){
                    if(!level.holdPregen(walk.get(next)))break;
                    held.put(next++,false);
                }
            }
            return passed!=before;
        }
        void close()throws IOException{
            for(var entry:held.entrySet())if(!entry.getValue()&&!level.unholdPregen(walk.get(entry.getKey())))
                throw new IOException("lost PREGEN hold during close");
            held.clear();
        }
    }
    StockPregenTasks(SavedWorldStart.StockPregenSave save,Map<String,TicketedStockLevel> levels)throws IOException{
        this.save=save;
        if(!(save.payload().children().get("tasks") instanceof ListTag rows)||rows.elements().size()>levels.size())throw new IOException("invalid pregen task list");
        var seen=new HashSet<String>();
        for(var raw:rows.elements()){
            if(!(raw instanceof CompoundTag row))throw new IOException("invalid pregen task");
            var task=new Task(row,levels);if(!seen.add(task.dimension))throw new IOException("duplicate pregen dimension");tasks.add(task);
        }
    }
    void step(long now,boolean giveWay)throws IOException{
        boolean changed=false;for(var task:tasks)changed|=task.step(now,giveWay);
        if(tasks.removeIf(task->task.passed==task.walk.size()))changed=true;
        if(changed)checkpoint();
    }
    private void checkpoint()throws IOException{
        var next=new LinkedHashMap<>(save.payload().children());
        next.put("tasks",new ListTag(10,tasks.stream().map(t->(Tag)t.row()).toList()));
        save.checkpoint(new CompoundTag(next));
    }
    void close()throws IOException{for(var task:tasks)task.close();}
    private static String text(CompoundTag row,String name)throws IOException{
        if(row.children().get(name) instanceof StringTag s)return s.value();throw new IOException("missing pregen "+name);
    }
    private static double num(CompoundTag row,String name,double fallback)throws IOException{
        var t=row.children().get(name);if(t==null)return fallback;
        if(t instanceof DoubleTag d)return d.value();if(t instanceof FloatTag f)return f.value();
        return integer(row,name,0);
    }
    private static long integer(CompoundTag row,String name,long fallback)throws IOException{
        var t=row.children().get(name);if(t==null)return fallback;
        if(t instanceof LongTag l)return l.value();if(t instanceof IntTag i)return i.value();
        if(t instanceof ShortTag s)return s.value();if(t instanceof ByteTag b)return b.value();
        throw new IOException("invalid pregen "+name);
    }
}
