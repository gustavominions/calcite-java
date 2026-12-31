package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Resumes a locally persisted native pregen task through its actual level's FULL owner.
 * Only a durable contiguous prefix is checkpointed; later ready chunks cannot skip a hole. */
final class StockPregenTasks {
    private static final int MAX_HELD = 8, WINDOW = MAX_HELD * 2, STARTS = 4;
    private static final long NS_PER_MS=1_000_000L,NATIVE_SAVE_NS=30_000_000_000L;
    private static final Set<String> STOCK_DIMENSIONS=Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final Set<String> TASK_FIELDS=Set.of("dimension","shape","pattern","center_x","center_z","radius","radius_z","passed","spent","paused");
    private final SavedWorldStart.StockPregenSave save;
    private final List<Task> tasks = new ArrayList<>();
    private final Map<String,TicketedStockLevel> levels;
    private Selection choice=new Selection("square","region",0,0,500,500);
    private String dimension="minecraft:overworld";
    private long logEvery=5_000,lastSave=Long.MIN_VALUE;
    private boolean silent;
    private boolean nativeCadence,touched;
    private long nativeSavedAt=Long.MIN_VALUE,lastStepNs=Long.MIN_VALUE;

    record Selection(String shape,String pattern,double x,double z,double rx,double rz) {
        Area area() throws IOException { return new Area(this); }
    }
    static final class Area {
        final Selection choice;final double rx,rz;final int minX,maxX,minZ,maxZ,cx,cz;
        final double[] px,pz;
        Area(Selection s)throws IOException{
            choice=s;rx=Math.max(0,s.rx);rz=Math.max(0,s.shape.equals("rectangle")||s.shape.equals("ellipse")?s.rz:s.rx);
            if(!Double.isFinite(s.x)||!Double.isFinite(s.z)||!Double.isFinite(s.rx)||!Double.isFinite(s.rz)
                ||Math.abs(s.x)+rx>29_999_984||Math.abs(s.z)+rz>29_999_984)
                throw new IOException("unsupported pregen bounds");
            if(!Set.of("region","concentric","spiral","loop").contains(s.pattern))throw new IOException("unknown pregen pattern");
            minX=(int)Math.ceil((s.x-rx-8)/16);maxX=(int)Math.floor((s.x+rx-8)/16);
            minZ=(int)Math.ceil((s.z-rz-8)/16);maxZ=(int)Math.floor((s.z+rz-8)/16);
            cx=(int)Math.floor(s.x/16);cz=(int)Math.floor(s.z/16);
            int points=switch(s.shape){case "triangle"->3;case "pentagon"->5;case "hexagon"->6;case "star"->10;
                case "square","rectangle","circle","ellipse","diamond"->0;default->throw new IOException("unknown pregen shape");};
            px=new double[points];pz=new double[points];
            for(int i=0;i<points;i++){double r=s.shape.equals("star")&&i%2!=0?rx*0.3819660112501051:rx;
                double a=6.283185307179586*i/points;px[i]=r*Math.sin(a);pz[i]=-r*Math.cos(a);}
        }
        boolean empty(){return maxX<minX||maxZ<minZ;}
        double middleX(int x){return 16d*x+8-choice.x;}
        boolean contains(int x,int z){
            if(x<minX||x>maxX||z<minZ||z>maxZ)return false;
            double dx=middleX(x),dz=16d*z+8-choice.z;
            return switch(choice.shape){
                case "square","rectangle"->Math.abs(dx)<=rx&&Math.abs(dz)<=rz;
                case "circle"->dx*dx+dz*dz<=rx*rx;
                case "ellipse"->rx>0&&rz>0&&(dx/rx)*(dx/rx)+(dz/rz)*(dz/rz)<=1;
                case "diamond"->Math.abs(dx)+Math.abs(dz)<=rx;
                default->polygon(dx,dz);
            };
        }
        private boolean polygon(double dx,double dz){
            boolean inside=false;int j=px.length-1;
            for(int i=0;i<px.length;j=i++)if((pz[i]>dz)!=(pz[j]>dz)&&dx<(px[j]-px[i])*(dz-pz[i])/(pz[j]-pz[i])+px[i])inside=!inside;
            return inside;
        }
        long count(){
            if(empty())return 0;
            if(choice.shape.equals("ellipse")&&(rx==0||rz==0))return 0;
            double[] crossings=new double[px.length];long total=0;
            for(int z=minZ;z<=maxZ;z++){
                double dz=16d*z+8-choice.z;
                if(px.length!=0){
                    int n=0,j=px.length-1;
                    for(int i=0;i<px.length;j=i++)if((pz[i]>dz)!=(pz[j]>dz))
                        crossings[n++]=(px[j]-px[i])*(dz-pz[i])/(pz[j]-pz[i])+px[i];
                    Arrays.sort(crossings,0,n);
                    for(int i=0;i+1<n;i+=2)total+=between(crossings[i],crossings[i+1]);
                }else{
                    double half=switch(choice.shape){
                        case "circle"->Math.sqrt(Math.max(0,rx*rx-dz*dz));
                        case "ellipse"->rx*Math.sqrt(Math.max(0,1-(dz/rz)*(dz/rz)));
                        case "diamond"->Math.max(0,rx-Math.abs(dz));
                        default->rx;
                    };
                    int lo=Math.max(minX,(int)Math.ceil((choice.x-half-8)/16)),hi=Math.min(maxX,(int)Math.floor((choice.x+half-8)/16));
                    while(lo>minX&&contains(lo-1,z))lo--;
                    while(lo<=hi&&!contains(lo,z))lo++;
                    while(hi<maxX&&contains(hi+1,z))hi++;
                    while(hi>=lo&&!contains(hi,z))hi--;
                    if(hi>=lo)total+=hi-lo+1;
                }
            }return total;
        }
        private long between(double a,double b){
            int lo=Math.max(minX,(int)Math.ceil((a+choice.x-8)/16));
            while(lo>minX&&middleX(lo-1)>=a)lo--;
            while(lo<=maxX&&middleX(lo)<a)lo++;
            int hi=Math.min(maxX,(int)Math.floor((b+choice.x-8)/16));
            while(hi<maxX&&middleX(hi+1)<b)hi++;
            while(hi>=minX&&middleX(hi)>=b)hi--;
            return hi<lo?0:hi-lo+1;
        }
    }
    /** Native coordinate walk, retaining only its cursor and at most one pending position. */
    static final class Walk {
        final Area a;final int reach;final long spiralPlaces;
        int x,z,rx,rz,ring,along,way,leg=1,legStep,legsAtLength;
        long taken;boolean ended;ChunkPos pending;
        Walk(Area a){
            this.a=a;reach=Math.max(0,Math.max(Math.max(a.cx-a.minX,a.maxX-a.cx),Math.max(a.cz-a.minZ,a.maxZ-a.cz)));
            spiralPlaces=(2L*reach+1)*(2L*reach+1);x=a.minX;z=a.minZ;rx=x>>5;rz=z>>5;ended=a.empty();
        }
        ChunkPos peek(){
            if(pending!=null)return pending;
            while(!ended){
                ChunkPos p=switch(a.choice.pattern){
                    case "loop"->row();case "region"->region();case "concentric"->ring();case "spiral"->spiral();
                    default->throw new AssertionError("validated pattern");
                };
                if(p!=null&&a.contains(p.x(),p.z()))return pending=p;
            }return null;
        }
        ChunkPos take(){ChunkPos at=peek();pending=null;return at;}
        // The native prefix is a long; skip complete row/region rectangles in one arithmetic turn
        // rather than rewalking billions of positions on a local saved task's cold start.
        void skip(long count)throws IOException{
            if(count==0)return;
            boolean fullRectangle=(a.choice.shape.equals("square")||a.choice.shape.equals("rectangle"))
                    &&a.contains(a.minX,a.minZ)&&a.contains(a.maxX,a.maxZ)
                    &&a.contains(a.minX,a.maxZ)&&a.contains(a.maxX,a.minZ);
            if(fullRectangle&&a.choice.pattern.equals("loop")){
                long width=a.maxX-a.minX+1L;
                z=a.minZ+(int)(count/width);x=a.minX+(int)(count%width);ended=z>a.maxZ;
                return;
            }
            if(fullRectangle&&a.choice.pattern.equals("region")){
                long width=a.maxX-a.minX+1L;
                for(;rz<=a.maxZ>>5;rz++){
                    int loZ=Math.max(a.minZ,rz<<5),hiZ=Math.min(a.maxZ,(rz<<5)+31),height=hiZ-loZ+1;
                    long rows=width*height;
                    if(count>=rows){count-=rows;continue;}
                    for(rx=a.minX>>5;rx<=a.maxX>>5;rx++){
                        int loX=Math.max(a.minX,rx<<5),hiX=Math.min(a.maxX,(rx<<5)+31),cellWidth=hiX-loX+1;
                        long region=(long)cellWidth*height;
                        if(count>=region){count-=region;continue;}
                        z=loZ+(int)(count/cellWidth);x=loX+(int)(count%cellWidth);return;
                    }
                    throw new IOException("pregen count disagrees with region walk");
                }
                if(count==0){ended=true;return;}
                throw new IOException("pregen count exceeds region walk");
            }
            for(long i=0;i<count;i++)if(take()==null)throw new IOException("pregen count disagrees with walk");
        }
        private ChunkPos row(){
            if(z>a.maxZ){ended=true;return null;}
            var p=new ChunkPos(x,z);if(++x>a.maxX){x=a.minX;z++;}return p;
        }
        private ChunkPos region(){
            while(rz<=(a.maxZ>>5)){
                int loX=Math.max(rx<<5,a.minX),hiX=Math.min((rx<<5)+31,a.maxX);
                int loZ=Math.max(rz<<5,a.minZ),hiZ=Math.min((rz<<5)+31,a.maxZ);
                x=Math.max(x,loX);z=Math.max(z,loZ);
                if(z<=hiZ&&x<=hiX){var p=new ChunkPos(x,z);if(++x>hiX){x=loX;z++;}return p;}
                if(++rx>(a.maxX>>5)){rx=a.minX>>5;rz++;}x=rx<<5;z=rz<<5;
            }ended=true;return null;
        }
        private ChunkPos ring(){
            if(ring>reach){ended=true;return null;}
            if(ring==0){ring++;return new ChunkPos(a.cx,a.cz);}
            int r=ring,side=along/(2*r),off=along%(2*r),dx,dz;
            switch(side){
                case 0->{dx=off-r;dz=-r;}case 1->{dx=r;dz=off-r;}
                case 2->{dx=r-off;dz=r;}default->{dx=-r;dz=r-off;}
            }
            if(++along==8*r){ring++;along=0;}
            return new ChunkPos(a.cx+dx,a.cz+dz);
        }
        private ChunkPos spiral(){
            if(taken>=spiralPlaces){ended=true;return null;}
            if(taken++==0){x=a.cx;z=a.cz;}
            else{
                switch(way){case 0->x++;case 1->z++;case 2->x--;default->z--;}
                if(++legStep==leg){legStep=0;way=(way+1)%4;if(++legsAtLength==2){legsAtLength=0;leg++;}}
            }return new ChunkPos(x,z);
        }
    }
    private static final class Task {
        final CompoundTag original;final String dimension;final TicketedStockLevel level;
        final Walk walk;final long total;boolean paused,nativeWalkEnded;
        long passed,next,spent,last=Long.MIN_VALUE,lastLog=Long.MIN_VALUE;int active;
        long remainderNs,lastPrecise=Long.MIN_VALUE;
        boolean givingWay;ChunkPos at;
        record Mark(long now,long done){}
        final ArrayDeque<Mark> marks=new ArrayDeque<>();
        record Held(ChunkPos pos,boolean done){}
        final LinkedHashMap<Long,Held> held=new LinkedHashMap<>();
        Task(CompoundTag row,Map<String,TicketedStockLevel> levels)throws IOException{
            original=row;dimension=text(row,"dimension");level=levels.get(dimension);
            if(level==null)throw new IOException("unknown pregen dimension");
            var area=new Selection(text(row,"shape"),text(row,"pattern"),num(row,"center_x",0),num(row,"center_z",0),
                    num(row,"radius",500),num(row,"radius_z",500)).area();
            total=area.count();walk=new Walk(area);
            passed=next=Math.min(total,Math.max(0,integer(row,"passed",0)));
            walk.skip(passed);
            spent=Math.max(0,integer(row,"spent",0));paused=integer(row,"paused",0)!=0;
            nativeWalkEnded=area.empty();
        }
        boolean canonical(){
            var f=original.children();
            if(!STOCK_DIMENSIONS.contains(dimension)||!f.keySet().equals(TASK_FIELDS)
                    ||!(f.get("passed") instanceof LongTag p)||p.value()<0||p.value()>total
                    ||!(f.get("spent") instanceof LongTag t)||t.value()<0||t.value()>Long.MAX_VALUE/NS_PER_MS
                    ||!(f.get("paused") instanceof ByteTag b)||(b.value()!=0&&b.value()!=1))return false;
            for(String field:List.of("center_x","center_z","radius","radius_z"))
                if(!(f.get(field) instanceof DoubleTag d)||!Double.isFinite(d.value())
                        ||field.startsWith("radius")&&d.value()<0)return false;
            return true;
        }
        CompoundTag row(boolean nativeOrder){
            if(!nativeOrder){
                var next=new LinkedHashMap<>(original.children());
                next.put("passed",new LongTag(passed));next.put("spent",new LongTag(spent));next.put("paused",new ByteTag((byte)(paused?1:0)));
                return new CompoundTag(next);
            }
            var selection=walk.a.choice;
            // Actual native Task.saved insertion, not persisted source or
            // Map.of's process-dependent iteration. Integer ms are emitted
            // only here; the live native interval retains its remainder.
            var next=new HashMap<String,Tag>();
            next.put("dimension",new StringTag(dimension));next.put("shape",new StringTag(selection.shape));
            next.put("pattern",new StringTag(selection.pattern));next.put("center_x",new DoubleTag(selection.x));
            next.put("center_z",new DoubleTag(selection.z));next.put("radius",new DoubleTag(selection.rx));next.put("radius_z",new DoubleTag(selection.rz));
            next.put("passed",new LongTag(passed));next.put("spent",new LongTag(spent));next.put("paused",new ByteTag((byte)(paused?1:0)));
            return new CompoundTag(next);
        }
        boolean step(long now,long nowNs,boolean giveWay,boolean exact)throws IOException{
            if(exact){
                if(lastPrecise!=Long.MIN_VALUE&&nowNs>lastPrecise){
                    long elapsed=nowNs-lastPrecise;
                    spent=Math.addExact(spent,elapsed/NS_PER_MS);
                    remainderNs+=elapsed%NS_PER_MS;
                    if(remainderNs>=NS_PER_MS){spent=Math.addExact(spent,1);remainderNs-=NS_PER_MS;}
                }
                lastPrecise=paused?Long.MIN_VALUE:nowNs;
            }else{
                if(last!=Long.MIN_VALUE&&now>last)spent=Math.addExact(spent,now-last);
                lastPrecise=Long.MIN_VALUE;remainderNs=0;
            }
            last=paused?Long.MIN_VALUE:now;
            long before=passed;
            for(var entry:held.entrySet())if(!entry.getValue().done()&&level.fullResident(entry.getValue().pos())){
                // FULL publication follows all physical body/light saves. These are non-journal
                // immediate-sync stock levels; no descriptor may outrun their durable records.
                if(!level.unholdPregen(entry.getValue().pos()))throw new IOException("lost PREGEN hold");
                entry.setValue(new Held(entry.getValue().pos(),true));active--;
            }
            while(held.containsKey(passed)&&held.get(passed).done())held.remove(passed++);
            givingWay=giveWay&&!paused;
            if(!paused&&!giveWay){
                for(int starts=0;starts<STARTS&&active<MAX_HELD&&held.size()<WINDOW;starts++){
                    if(next>=total){
                        // Native Walk.next must actually observe the end;
                        // a paused last held slot doesn't finish a walk
                        // whose final start filled the per-turn window.
                        if(exact){
                            if(walk.peek()!=null)throw new IOException("pregen count disagrees with native terminal walk");
                            nativeWalkEnded=true;
                        }
                        break;
                    }
                    ChunkPos at=walk.peek();if(at==null)throw new IOException("pregen count disagrees with walk");
                    if(!level.holdPregen(at))break;
                    walk.take();held.put(next++,new Held(at,false));active++;this.at=at;
                }
            }
            if(marks.isEmpty()||now-marks.getLast().now()>=1000){
                marks.addLast(new Mark(now,next-active));
                while(marks.size()>1&&now-marks.getFirst().now()>10_000)marks.removeFirst();
            }
            return passed!=before;
        }
        void close()throws IOException{
            for(var entry:held.entrySet())if(!entry.getValue().done()&&!level.unholdPregen(entry.getValue().pos()))
                throw new IOException("lost PREGEN hold during close");
            held.clear();active=0;
        }
    }
    StockPregenTasks(SavedWorldStart.StockPregenSave save,Map<String,TicketedStockLevel> levels)throws IOException{
        this(save,levels,Long.MIN_VALUE,false);
    }
    StockPregenTasks(SavedWorldStart.StockPregenSave save,Map<String,TicketedStockLevel> levels,long startedAtNs,boolean ordinaryNative)throws IOException{
        this.save=save;this.levels=Map.copyOf(levels);nativeSavedAt=startedAtNs;
        if(!(save.payload().children().get("tasks") instanceof ListTag rows)||rows.elements().size()>levels.size())throw new IOException("invalid pregen task list");
        nativeCadence=ordinaryNative&&save.canonicalNativeEnvelope()&&save.payload().children().keySet().equals(Set.of("tasks"))
                &&(rows.elementType()==10||rows.elementType()==0&&rows.elements().isEmpty());
        var seen=new HashSet<String>();
        for(var raw:rows.elements()){
            if(!(raw instanceof CompoundTag row))throw new IOException("invalid pregen task");
            var task=new Task(row,levels);if(!seen.add(task.dimension))throw new IOException("duplicate pregen dimension");
            nativeCadence&=task.canonical();tasks.add(task);
        }
        touched=!tasks.isEmpty();
    }
    /** Paused work remains a native pregen task until cancel or completion. */
    boolean pending(){return !tasks.isEmpty();}
    void step(long now,boolean giveWay)throws IOException{stepNanos(Math.multiplyExact(now,NS_PER_MS),giveWay);}
    void stepNanos(long nowNs,boolean giveWay)throws IOException{stepNanos(nowNs,giveWay,!giveWay);}
    void stepNanos(long nowNs,boolean giveWay,boolean ordinaryRoster)throws IOException{
        lastStepNs=nowNs;long now=nowNs/NS_PER_MS;
        // Existing older/unknown source or any observed peers retain
        // the previous per-prefix scalar save path. Publish a deferred
        // prefix at this transition, never carry it into a new roster.
        boolean retireNative=nativeCadence&&!ordinaryRoster;
        if(retireNative)nativeCadence=false;
        if(nativeCadence){
            if(nativeSavedAt==Long.MIN_VALUE)nativeSavedAt=nowNs;
            // Native pregen_step_opt removes and saves each completed
            // task in level order before stepping the following task.
            for(int i=0;i<tasks.size();){
                var task=tasks.get(i);task.step(now,nowNs,false,true);
                if(task.passed==task.total&&task.nativeWalkEnded){
                    tasks.remove(i);checkpoint(nowNs);System.out.println(doneLine(task));
                }else i++;
            }
            if(!tasks.isEmpty()&&nowNs-nativeSavedAt>=NATIVE_SAVE_NS)checkpoint(nowNs);
        }else{
            boolean changed=false;for(var task:tasks)changed|=task.step(now,nowNs,giveWay,false);
            var finished=tasks.stream().filter(task->task.passed==task.total).toList();
            if(!finished.isEmpty()){tasks.removeAll(finished);changed=true;}
            if(lastSave==Long.MIN_VALUE)lastSave=now;
            if(changed||retireNative&&touched||!tasks.isEmpty()&&now-lastSave>=30_000){checkpoint(nowNs);lastSave=now;}
            for(var task:finished)System.out.println(doneLine(task));
        }
        if(!silent)for(var task:tasks)if(!task.paused&&(task.lastLog==Long.MIN_VALUE||now-task.lastLog>=logEvery)){
            task.lastLog=now;System.out.println(line(task));
        }
    }
    /** Native autosave only after actual local task source has been
     * touched. No new save hook for legacy or peer-held descriptors. */
    void autosaveNative(long nowNs,boolean peerPresent)throws IOException{
        if(nativeCadence&&peerPresent){
            nativeCadence=false;if(touched)checkpoint(nowNs);return;
        }
        if(nativeCadence&&touched)checkpoint(nowNs);
    }
    /** Only the verified local holder calls this direct owner method. No
     * guest, remote command, function, macro, or command-block dispatch. */
    List<String> local(String command,int spawnX,int spawnZ)throws IOException{
        return localAtNanos(command,spawnX,spawnZ,lastStepNs==Long.MIN_VALUE?0:lastStepNs);
    }
    List<String> localAtNanos(String command,int spawnX,int spawnZ,long nowNs)throws IOException{
        String[] w=command.split(" +",-1);
        if(w.length<2||!w[0].equals("pregen"))return List.of("Unknown pregen command");
        String action=w[1];Selection old=choice;
        try{
            return switch(action){
                case "start"->{
                    exact(w,2);if(tasks.stream().anyMatch(t->t.dimension.equals(dimension)))yield List.of("Pregen is already running in "+dimension+": cancel it first");
                    var task=new Task(choiceRow(),levels);
                    if(task.total==0)yield List.of("The selection holds no chunks: a chunk's in it where its middle is");
                    boolean oldCadence=nativeCadence;nativeCadence&=task.canonical();
                    tasks.add(task);try{checkpoint(nowNs);}catch(IOException|RuntimeException e){tasks.remove(task);nativeCadence=oldCadence;throw e;}
                    touched=true;
                    yield List.of("Pregenerating "+task.total+" chunks in "+dimension+": "+describe(choice));
                }
                case "pause","continue"->{
                    exact(w,2);boolean pause=action.equals("pause");var changed=tasks.stream().filter(t->t.paused!=pause).toList();
                    if(changed.isEmpty())yield List.of(pause?"No pregen is running":"No pregen is paused");
                    changed.forEach(t->t.paused=pause);
                    try{checkpoint(nowNs);}catch(IOException|RuntimeException e){changed.forEach(t->t.paused=!pause);throw e;}
                    // The next step charges the elapsed part of the previous running turn.

                    if(!pause)changed.forEach(t->t.marks.clear());
                    yield List.of((pause?"Paused pregen in ":"Carrying on with pregen in ")+names(changed));
                }
                case "cancel"->{
                    exact(w,2);if(tasks.isEmpty())yield List.of("No pregen is running");
                    var removed=List.copyOf(tasks);tasks.clear();
                    try{checkpoint(nowNs);}catch(IOException|RuntimeException e){tasks.addAll(removed);throw e;}
                    for(var task:removed)task.close();
                    yield List.of("Cancelled pregen in "+names(removed));
                }
                case "progress"->{exact(w,2);yield tasks.isEmpty()?List.of("No pregen is running"):tasks.stream().map(StockPregenTasks::line).toList();}
                case "selection"->{exact(w,2);yield List.of("Pregen selection: "+dimension+", "+describe(choice)+", "+choice.area().count()+" chunks");}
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
    private static String duration(long seconds){
        if(seconds<60)return seconds+" s";
        if(seconds<3600)return seconds/60+" m "+twoDigits(seconds%60)+" s";
        return seconds/3600+" h "+twoDigits(seconds/60%60)+" m";
    }
    private static String twoDigits(long n){return (n<10?"0":"")+n;}
    private static String line(Task t){
        long done=t.next-t.active;
        double pct=t.total==0?100:(double)done*100/t.total;
        var out=new StringBuilder("Pregen ").append(t.dimension).append(": ").append(done).append(" of ").append(t.total)
                .append(" chunks (").append(String.format(Locale.ROOT,"%.2f",pct)).append("%)");
        double rate=-1;
        if(!t.paused&&t.marks.size()>1){
            var first=t.marks.getFirst();var last=t.marks.getLast();
            if(last.now()>first.now())rate=(double)(last.done()-first.done())*1000/(last.now()-first.now());
        }
        if(rate>=0)out.append(", ").append((long)Math.floor(rate+0.5)).append(" a second");
        out.append(", ").append(duration(t.spent/1000)).append(" spent");
        if(rate>0)out.append(", ").append(duration((long)Math.ceil((t.total-done)/rate))).append(" left");
        if(t.at!=null)out.append(", at ").append(t.at.x()).append(", ").append(t.at.z());
        if(t.givingWay)out.append(", giving way to players");
        if(t.paused)out.append(", paused");
        return out.toString();
    }
    private static String doneLine(Task t){
        String out="Pregen "+t.dimension+" done: "+t.total+" chunks in "+duration(t.spent/1000);
        return t.spent>0?out+", "+(long)Math.floor((double)t.total*1000/t.spent+0.5)+" a second":out;
    }
    private static String describe(Selection s){
        String pattern=switch(s.pattern){case "region"->"region by region";case "concentric"->"in concentric rings";case "spiral"->"in a spiral";default->"row by row";};
        return "a "+s.shape+" around "+blocks(s.x)+", "+blocks(s.z)+", radius "+blocks(s.rx)+
                (s.shape.equals("rectangle")||s.shape.equals("ellipse")?" by "+blocks(s.rz):"")+", "+pattern;
    }
    private void checkpoint(long nowNs)throws IOException{
        var next=new LinkedHashMap<>(save.payload().children());
        next.put("tasks",new ListTag(nativeCadence&&tasks.isEmpty()?0:10,tasks.stream().map(t->(Tag)t.row(nativeCadence)).toList()));
        if(nativeCadence){save.checkpointNative(new CompoundTag(next));nativeSavedAt=nowNs;}
        else save.checkpoint(new CompoundTag(next));
    }
    void close()throws IOException{
        IOException failure=null;
        try{if(!tasks.isEmpty()||nativeCadence&&touched)checkpoint(lastStepNs==Long.MIN_VALUE?nativeSavedAt:lastStepNs);}catch(IOException e){failure=e;}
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
