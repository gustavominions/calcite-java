package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.world.WorldgenRandom.Legacy;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Speculative selection of random tick positions on detached regional section summaries.
 * The owner preallocates position-stream starts, never lends RNG or a writable world.
 * Actual precipitation, active sections, masks and all callbacks are rechecked in source order. */
final class RegionalWeatherSelections {
    record Section(int index,long mask,int start,int end){}
    record Selection(Section section,long rolls,int[] states,WeatherProposalPlan.Admission admission){}
    private record Column(WeatherProposalPlan.Admission admission,List<Section> sections){}
    private record Result(ChunkPos column,Map<Integer,Selection> sections){}
    private final Map<ChunkPos,Result> ready;
    private RegionalWeatherSelections(Map<ChunkPos,Result> ready){this.ready=ready;}
    Selection get(ChunkPos column,int section,TicketedStockLevel level){
        var result=ready.get(column);if(result==null)return null;
        var sel=result.sections.get(section);
        return sel!=null&&sel.admission.current(level)?sel:null;
    }
    private static int step(int current){return current*3+1013904223;}

    static RegionalWeatherSelections prepare(RegionLayout.Snapshot layout,int dimension,List<ChunkPos> columns,
            TicketedStockLevel level,int speed,int blockRandom,Legacy.State random,Executor executor){
        if(layout==null||!layout.playersApart(dimension)||Runtime.getRuntime().availableProcessors()<2||
                columns.size()<8||columns.size()>512||speed<1||speed>64||random==null)return null;
        return prepare(WeatherProposalPlan.capture(layout,dimension,columns,level),level,speed,blockRandom,random,executor);
    }

    static RegionalWeatherSelections prepare(WeatherProposalPlan plan,TicketedStockLevel level,int speed,int blockRandom,
            Legacy.State random,Executor executor){
        if(!plan.dispatch())return null;
        var regions=new TreeMap<Integer,List<Column>>();
        var detached=Legacy.fromState(random);
        int next=blockRandom;
        try{
            for(var admission:plan.ordered()){
                // The level's ordinary stream still covers undispatched centers. Its clone
                // predicts only the position starts; those centers never enter a worker lane.
                var column=admission.center();
                var chunk=level.editable(new calcite.world.ChunkPos(column.x(),column.z()));
                if(chunk.isEmpty())continue;
                // The clone cannot model gameplay callback draws. Its predicted
                // starts are lower-cost proposals, not an authoritative RNG receipt.
                for(int roll=0;roll<speed;roll++)if(detached.nextInt(48)==0)next=step(next);
                var world=chunk.orElseThrow().world();
                var sections=new ArrayList<Section>();
                for(int i=0;i<world.sectionCount();i++){
                    var counts=world.counts(i);
                    if(counts.ticking()==0&&counts.tickingFluid()==0)continue;
                    int start=next;
                    for(int roll=0;roll<speed;roll++)next=step(next);
                    if(admission.ready())sections.add(new Section(i,world.randomTickMask(i),start,next));
                }
                if(!sections.isEmpty()){
                    regions.computeIfAbsent(admission.slot(),k->new ArrayList<>()).add(new Column(admission,List.copyOf(sections)));
                }
            }
        }catch(IOException unavailable){return null;}
        if(regions.size()<2)return null;
        int count=Math.min(regions.size(),Math.min(8,Runtime.getRuntime().availableProcessors()));
        var lanes=new ArrayList<ArrayList<Column>>(count);
        for(int i=0;i<count;i++)lanes.add(new ArrayList<>());
        int n=0;for(var group:regions.values())lanes.get(n++%count).addAll(group);
        var jobs=new ArrayList<CompletableFuture<List<Result>>>(count);
        for(var lane:lanes){
            var cut=List.copyOf(lane);
            jobs.add(CompletableFuture.supplyAsync(()->{
                var out=new ArrayList<Result>(cut.size());
                for(var column:cut){
                    var bySection=new LinkedHashMap<Integer,Selection>();
                    for(var section:column.sections){
                        int current=section.start;long rolls=0;int size=0;int[] states=new int[speed];
                        for(int roll=0;roll<speed;roll++){
                            current=step(current);int bits=current>>2;
                            int group=(((bits>>16)&15)<<2)|(((bits>>8)&15)>>2);
                            if((section.mask&(1L<<group))!=0){rolls|=1L<<roll;states[size++]=current;}
                        }
                        if(current!=section.end)throw new IllegalStateException("regional weather RNG receipt mismatch");
                        bySection.put(section.index,new Selection(section,rolls,Arrays.copyOf(states,size),column.admission));
                    }
                    out.add(new Result(column.admission.center(),Map.copyOf(bySection)));
                }
                return out;
            },executor));
        }
        CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).join();
        var result=new HashMap<ChunkPos,Result>();
        for(var job:jobs)for(var column:job.join())
            if(result.putIfAbsent(column.column,column)!=null)throw new IllegalStateException("duplicate regional weather receipt");
        return new RegionalWeatherSelections(Map.copyOf(result));
    }
}
