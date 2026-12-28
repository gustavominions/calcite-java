package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Resumes a locally persisted native pregen task through its actual level's FULL owner.
 * Only a durable contiguous prefix is checkpointed; later ready chunks cannot skip a hole. */
final class StockPregenTasks {
    private static final int MAX_AREA = 1 << 18, MAX_HELD = 8, WINDOW = MAX_HELD * 2, STARTS = 4;
    private final SavedWorldStart.StockPregenSave save;
    private final List<Task> tasks = new ArrayList<>();
    private final Map<String,TicketedStockLevel> levels;
    private Selection choice=new Selection("square","region",0,0,500,500);
    private String dimension="minecraft:overworld";
    private long logEvery=5_000,lastLog=Long.MIN_VALUE,lastSave=Long.MIN_VALUE;
    private boolean silent;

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
        final List<ChunkPos> walk;boolean paused;
        int passed,next,active;long spent,last=Long.MIN_VALUE;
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
            var next=new LinkedHashMap<>(original.children());next.put("passed",new LongTag(passed));next.put("spent",new LongTag(spent));next.put("paused",new ByteTag((byte)(paused?1:0)));return new CompoundTag(next);
        }
        boolean step(long now,boolean giveWay)throws IOException{
            if(last!=Long.MIN_VALUE&&now>last)spent=Math.addExact(spent,now-last);
            last=paused?Long.MIN_VALUE:now;
            int before=passed;
            for(var entry:held.entrySet())if(!entry.getValue()&&level.fullResident(walk.get(entry.getKey()))){
                // FULL publication follows all physical body/light saves. These are non-journal
                // immediate-sync stock levels; no descriptor may outrun their durable records.
                if(!level.unholdPregen(walk.get(entry.getKey())))throw new IOException("lost PREGEN hold");
                entry.setValue(true);active--;
            }
            while(Boolean.TRUE.equals(held.get(passed)))held.remove(passed++);
            if(!paused&&!giveWay){
                for(int starts=0;starts<STARTS&&active<MAX_HELD&&held.size()<WINDOW&&next<walk.size();starts++){
                    if(!level.holdPregen(walk.get(next)))break;
                    held.put(next++,false);active++;
                }
            }
            return passed!=before;
        }
        void close()throws IOException{
            for(var entry:held.entrySet())if(!entry.getValue()&&!level.unholdPregen(walk.get(entry.getKey())))
                throw new IOException("lost PREGEN hold during close");
            held.clear();active=0;
        }
    }
    StockPregenTasks(SavedWorldStart.StockPregenSave save,Map<String,TicketedStockLevel> levels)throws IOException{
        this.save=save;this.levels=Map.copyOf(levels);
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
        if(lastSave==Long.MIN_VALUE)lastSave=now;
        if(changed||!tasks.isEmpty()&&now-lastSave>=30_000){checkpoint();lastSave=now;}
        if(!silent&&!tasks.isEmpty()&&(lastLog==Long.MIN_VALUE||now-lastLog>=logEvery)){
            lastLog=now;for(var task:tasks)if(!task.paused)System.out.println(line(task));
        }
    }
    /** Only the verified local holder calls this direct owner method. No
     * guest, remote command, function, macro, or command-block dispatch. */
    List<String> local(String command,int spawnX,int spawnZ)throws IOException{
        String[] w=command.split(" +",-1);
        if(w.length<2||!w[0].equals("pregen"))return List.of("Unknown pregen command");
        String action=w[1];Selection old=choice;
        try{
            return switch(action){
                case "start"->{
                    exact(w,2);if(tasks.stream().anyMatch(t->t.dimension.equals(dimension)))yield List.of("Pregen is already running in "+dimension+": cancel it first");
                    var task=new Task(choiceRow(),levels);
                    if(task.walk.isEmpty())yield List.of("The selection holds no chunks: a chunk's in it where its middle is");
                    tasks.add(task);try{checkpoint();}catch(IOException|RuntimeException e){tasks.remove(task);throw e;}
                    yield List.of("Pregenerating "+task.walk.size()+" chunks in "+dimension+": "+describe(choice));
                }
                case "pause","continue"->{
                    exact(w,2);boolean pause=action.equals("pause");var changed=tasks.stream().filter(t->t.paused!=pause).toList();
                    if(changed.isEmpty())yield List.of(pause?"No pregen is running":"No pregen is paused");
                    changed.forEach(t->t.paused=pause);
                    try{checkpoint();}catch(IOException|RuntimeException e){changed.forEach(t->t.paused=!pause);throw e;}
                    // The next step charges the elapsed part of the previous running turn.

                    yield List.of((pause?"Paused pregen in ":"Carrying on with pregen in ")+names(changed));
                }
                case "cancel"->{
                    exact(w,2);if(tasks.isEmpty())yield List.of("No pregen is running");
                    var removed=List.copyOf(tasks);tasks.clear();
                    try{checkpoint();}catch(IOException|RuntimeException e){tasks.addAll(removed);throw e;}
                    for(var task:removed)task.close();
                    yield List.of("Cancelled pregen in "+names(removed));
                }
                case "progress"->{exact(w,2);yield tasks.isEmpty()?List.of("No pregen is running"):tasks.stream().map(StockPregenTasks::line).toList();}
                case "selection"->{exact(w,2);yield List.of("Pregen selection: "+dimension+", "+describe(choice)+", "+choice.walk().size()+" chunks");}
                case "dimension","world"->{
                    exact(w,3);String dim=w[2].contains(":")?w[2]:"minecraft:"+w[2];
                    if(!levels.containsKey(dim))yield List.of("Unknown dimension "+dim);
                    dimension=dim;yield List.of("Pregen dimension set to "+dim);
                }
                case "center"->{
                    if(w.length==2)yield List.of("This command requires a player");
                    exact(w,4);double x=finite(w[2]),z=finite(w[3]);choice=new Selection(old.shape,old.pattern,x,z,old.rx,old.rz);
                    yield List.of("Pregen center set to "+blocks(x)+", "+blocks(z));
                }
                case "spawn"->{exact(w,2);choice=new Selection(old.shape,old.pattern,spawnX,spawnZ,old.rx,old.rz);
                    yield List.of("Pregen center set to the world's spawn, "+spawnX+", "+spawnZ);}
                case "worldborder"->{exact(w,2);choice=new Selection("square",old.pattern,0,0,29_999_984,29_999_984);
                    yield List.of("Pregen selection set to the world border: "+describe(choice));}
                case "radius"->{
                    if(w.length!=3&&w.length!=4)throw new IllegalArgumentException("radius");
                    double x=radius(w[2]),z=w.length==4?radius(w[3]):x;choice=new Selection(old.shape,old.pattern,old.x,old.z,x,z);
                    yield List.of("Pregen radius set to "+blocks(x)+(w.length==4?" by "+blocks(z):""));
                }
                case "shape"->{exact(w,3);if(!Set.of("square","rectangle","circle","ellipse","diamond","triangle","pentagon","hexagon","star").contains(w[2]))throw new IllegalArgumentException("shape");
                    choice=new Selection(w[2],old.pattern,old.x,old.z,old.rx,old.rz);yield List.of("Pregen shape set to "+w[2]);}
                case "pattern"->{exact(w,3);if(!Set.of("region","concentric","spiral","loop").contains(w[2]))throw new IllegalArgumentException("pattern");
                    choice=new Selection(old.shape,w[2],old.x,old.z,old.rx,old.rz);yield List.of("Pregen pattern set to "+w[2]);}
                case "quiet"->{exact(w,3);int seconds=Integer.parseInt(w[2]);if(seconds<0)throw new IllegalArgumentException("seconds");logEvery=1000L*seconds;
                    yield List.of("Pregen progress is logged every "+seconds+" seconds");}
                case "silent"->{exact(w,2);silent=!silent;yield List.of(silent?"Pregen progress is no longer logged":"Pregen progress is logged again");}
                default->List.of("Unknown pregen command");
            };
        }catch(IllegalArgumentException invalid){choice=old;return List.of("Invalid pregen "+action);}
    }
    private CompoundTag choiceRow(){
        return new CompoundTag(Map.of("dimension",new StringTag(dimension),"shape",new StringTag(choice.shape),"pattern",new StringTag(choice.pattern),
                "center_x",new DoubleTag(choice.x),"center_z",new DoubleTag(choice.z),"radius",new DoubleTag(choice.rx),"radius_z",new DoubleTag(choice.rz),
                "passed",new LongTag(0),"spent",new LongTag(0),"paused",new ByteTag((byte)0)));
    }
    private static void exact(String[] words,int count){if(words.length!=count)throw new IllegalArgumentException("wrong argument count");}
    private static double finite(String word){
        if(!word.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"))throw new IllegalArgumentException("not a double");
        double v=Double.parseDouble(word);if(!Double.isFinite(v))throw new IllegalArgumentException("nonfinite");return v;
    }
    private static double radius(String word){double v=finite(word);if(v<0||v>29_999_984)throw new IllegalArgumentException("radius range");return v;}
    private static String blocks(double v){return v==Math.floor(v)&&Math.abs(v)<1e15?Long.toString((long)v):Double.toString(v);}
    private static String names(List<Task> tasks){return String.join(", ",tasks.stream().map(t->t.dimension).toList());}
    private static String line(Task task){return "Pregen in "+task.dimension+": "+(task.next-task.active)+" of "+task.walk.size()+" chunks"+(task.paused?" (paused)":"");}
    private static String describe(Selection s){
        String pattern=switch(s.pattern){case "region"->"region by region";case "concentric"->"in concentric rings";case "spiral"->"in a spiral";default->"row by row";};
        return "a "+s.shape+" around "+blocks(s.x)+", "+blocks(s.z)+", radius "+blocks(s.rx)+
                (s.shape.equals("rectangle")||s.shape.equals("ellipse")?" by "+blocks(s.rz):"")+", "+pattern;
    }
    private void checkpoint()throws IOException{
        var next=new LinkedHashMap<>(save.payload().children());
        next.put("tasks",new ListTag(10,tasks.stream().map(t->(Tag)t.row()).toList()));
        save.checkpoint(new CompoundTag(next));
    }
    void close()throws IOException{
        IOException failure=null;
        try{if(!tasks.isEmpty())checkpoint();}catch(IOException e){failure=e;}
        for(var task:tasks)try{task.close();}catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        if(failure!=null)throw failure;
    }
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
