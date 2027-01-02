package calcite.runtime;

import calcite.game.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.function.IntConsumer;

/** Native player_fluids -> player base air -> non-sprinting
 * Living.travel_in_water -> body_back/STEP/inside/snap, for a continuously
 * witnessed already held on-foot player. No first-tick or prior swim
 * state guess, fluid-exit collision, or new receiver/flow authority. */
final class StockPlayerWaterTravel {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=REG.blockTypeId("minecraft:water"),
            STONE=REG.blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
    record Wet(StockPlayerTravel.Turn body){}
    static boolean water(int state){return state>0&&state<REG.blockStates().size()&&REG.blockType(state)==WATER;}
    private static int floor(double x){return (int)Math.floor(x);}
    private static void eventReads(NativeResidentChunkReads.Plan plan,Vec3 p){
        int x=floor(p.x()),z=floor(p.z());
        for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
            plan.peek(new BlockPos(cx<<4,0,cz<<4));
    }
    private static float speed(Vec3 v){
        return (float)Math.sqrt(v.x()*v.x()*(double).2F+v.y()*v.y()+v.z()*v.z()*(double).2F);
    }
    static Wet begin(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot snapshot,
            TicketedStockLevel level,boolean priorWet,int air,IntConsumer baseAir)throws IOException{
        var motion=source.motion();var random=source.random();var delegate=source.fluids();
        if(source.level()!=level||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot)
                ||random==null||!random.precise()||delegate==null||!delegate.ownedBy(level)
                ||air< -19||air>300||motion.heldWaterServerVector(snapshot.physics().velocity())==null)return null;
        var feet=snapshot.position();var column=ChunkPos.containing(feet.x(),feet.z());
        long publication=level.fullResidencyOrder(column);var held=level.editable(column).orElse(null);
        if(held==null||publication==0)return null;
        var world=held.world();var box=snapshot.box();
        var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        var reads=new Reads(level,delegate,plan,column);
        var pose=snapshot.profile().body().pose();
        double eye=feet.y()+pose.eyeHeight(snapshot.profile().body().scale());
        var fluid=FluidCurrents.at(reads,box,false,new FluidCurrents.Eyes(floor(feet.x()),eye,floor(feet.z())));
        if(!reads.valid||!(fluid.waterDepth()>0)||fluid.lavaDepth()>0||fluid.lavaEyes()||!fluid.swimmable()
                ||fluid.waterEyes()&&air<=-19||fluid.waterEyes()!=fluid.swimmableEyes())return null;
        // Already non-sprinting for the witnessed body lifetime (no
        // unsupported sprint command history, no swimming modifier).
        // Native player current is its mean, never the mob normalization.
        var initial=snapshot.physics().velocity();
        var pushed=fluid.waterCurrent().push(.014,true,initial);
        var wanted=motion.heldWaterServerVector(pushed);if(wanted==null)return null;
        var shell=LiveItemEntities.dryCarryShell(box.sweep(wanted.x(),wanted.y(),wanted.z()));
        if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)
                ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!source.border().contains(shell)
                ||!source.items().stockPlayerAirTravelEmpty(box,wanted))return null;
        int y0=floor(shell.minY()),y1=floor(shell.maxY());
        if(y0<world.minY()||y1>=world.maxYExclusive())return null;
        double bottom=Math.min(feet.y(),feet.y()+wanted.y());
        for(int z=floor(shell.minZ());z<=floor(shell.maxZ());z++)
            for(int y=y0;y<=y1;y++)for(int x=floor(shell.minX());x<=floor(shell.maxX());x++){
                int state=world.block(x&15,y,z&15);
                if(state!=0&&!water(state)&&!(state==STONE&&y+1.0<=bottom))return null;
            }
        var body=motion.prepareHeldWaterServerTravel(pushed,p->water(world.block(floor(p.x())&15,
                floor(p.y()-(double)1e-5F),floor(p.z())&15)));
        if(body==null)return null;
        boolean splash=!priorWet,swim=body.stepped();
        if(splash&&(source.step()==null||!source.items().stockPlayerStepEmpty(feet))||
                swim&&(source.step()==null||!source.items().stockPlayerStepEmpty(body.end()))){
            body.close();return null;
        }
        if(splash)eventReads(plan,feet);
        // player_base_hurts in_wall/actual eye, then travel's collider,
        // standing and optional SWIM post, slow_by_block and inside.
        var at=new BlockPos(floor(feet.x()),floor(eye),floor(feet.z()));plan.load(at);
        if(swim){eventReads(plan,body.end());plan.load(at);}
        if(level.fullResidencyOrder(column)!=publication||!level.acceptResidentReads(plan)){body.close();return null;}

        StockPlayerTravel.Turn turn=null;
        try{
            if(splash){
                float volume=Math.min(1F,speed(initial)*.2F);
                float pitch=1F+(random.nextFloat()-random.nextFloat())*.4F;
                int n=(int)Math.ceil(1F+pose.width(1F)*20F);
                for(int i=0;i<n*5;i++)random.nextDouble();
                source.step().accept(new StockPlayerTravel.Step(feet,entity,
                        volume<.25F?"minecraft:entity.player.splash":"minecraft:entity.player.splash.high_speed",volume,pitch));
            }
            baseAir.accept(fluid.waterEyes()?air-1:Math.min(300,air+4));
            StockPlayerTravel.Step sound=null;
            try(var bodyRandom=random.lendBody()){
                if(swim){
                    float volume=Math.min(1F,speed(wanted)*.35F);
                    float pitch=1F+(bodyRandom.nextFloat()-bodyRandom.nextFloat())*.4F;
                    sound=new StockPlayerTravel.Step(body.end(),entity,"minecraft:entity.player.swim",volume,pitch);
                }
                body.bodyBack();
                bodyRandom.bodyBack();
            }
            turn=new StockPlayerTravel.Turn(source,body,entity);
            if(!feet.equals(motion.snapshot().position()))turn.publishView();
            if(sound!=null)source.step().accept(sound);
            return new Wet(turn);
        }catch(RuntimeException failure){
            if(turn!=null)turn.close();else body.close();
            random.unproved();throw failure;
        }
    }

    /** Source-native ordered fluid facts from exactly the current held
     * column, adjacent geometry and ordinary water states only. */
    private static final class Reads implements FluidCurrents.Blocks{
        final TicketedStockLevel level;final LiveFluidCurrents source;final NativeResidentChunkReads.Plan plan;final ChunkPos column;
        boolean valid=true;
        Reads(TicketedStockLevel level,LiveFluidCurrents source,NativeResidentChunkReads.Plan plan,ChunkPos column){
            this.level=level;this.source=source;this.plan=plan;this.column=column;
        }
        @Override public int state(BlockPos p){
            var state=level.block(p);
            if(state.isEmpty()||p.chunk().pack()!=column.pack()){valid=false;return 0;}
            int s=state.getAsInt();if(s!=0&&s!=STONE&&!StockPlayerWaterTravel.water(s))valid=false;
            plan.load(p);return s;
        }
        @Override public boolean loaded(int x,int z,int y){
            boolean ok=column.equals(new ChunkPos(x,z))&&level.fullResidencyOrder(column)!=0&&source.loaded(x,z,y);
            if(ok)plan.peek(new BlockPos(x<<4,y,z<<4));else valid=false;return ok;
        }
        @Override public boolean hasFluidSections(int x,int z,int y0,int y1){return source.hasFluidSections(x,z,y0,y1);}
        @Override public int emptyFluid(){return source.emptyFluid();}
        @Override public FlowingFluid.Liquid fluid(int s){return source.fluid(s);}
        @Override public boolean water(int f){return source.water(f);}
        @Override public boolean lava(int f){return source.lava(f);}
        @Override public boolean swimmable(int f){return source.swimmable(f);}
        @Override public boolean fluidFlowBlocker(int s){return source.fluidFlowBlocker(s);}
        @Override public boolean ice(int s){return source.ice(s);}
        @Override public boolean sturdy(int s,BlockPos p,FlowingFluid.Direction d){return source.sturdy(s,p,d);}
    }
}
