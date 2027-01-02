package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.*;
import java.io.IOException;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** The actual stock selected crop, stem or lower pitcher turn. Native
 * growth_speed's ordered FULL reads and bounded level RNG are one source
 * receipt. No holder request is made for an unowned neighborhood.
 * All growth setters retain their existing physical publication path. */
final class LiveStockCropTicks {
    private enum Kind { CROP, STEM, PITCHER }
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Kind[] KINDS=types();
    private static Kind[] types(){
        var out=new Kind[REG.blockTypeCount()];
        for(String name:new String[]{"wheat","carrots","potatoes","beetroots","torchflower_crop"})
            out[REG.blockTypeId("minecraft:"+name)]=Kind.CROP;
        for(String name:new String[]{"pumpkin_stem","melon_stem"})out[REG.blockTypeId("minecraft:"+name)]=Kind.STEM;
        out[REG.blockTypeId("minecraft:pitcher_crop")]=Kind.PITCHER;
        return out;
    }
    private static Kind kind(int state){
        int block=REG.blockType(state);return block>=0&&block<KINDS.length?KINDS[block]:null;
    }
    private static final class Reads implements ToIntFunction<calcite.world.BlockPos>{
        final TicketedStockLevel level;
        final LivePlayWorld world;
        final NativeResidentChunkReads.Plan plan;
        final int min,max;
        boolean complete=true;
        Reads(TicketedStockLevel level,LivePlayWorld world,WorldChunk source){
            this.level=level;this.world=world;min=source.minY();max=source.maxYExclusive();
            plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        }
        @Override public int applyAsInt(calcite.world.BlockPos p){
            // Native collision_state returns void air outside height;
            // never issue a loading/full receipt there. Across invalid
            // coordinates leave the pre-existing scalar branch untouched.
            if(p.x()<-30_000_000||p.x()>=30_000_000||p.z()<-30_000_000||p.z()>=30_000_000){
                complete=false;return 0;
            }
            if(p.y()<min||p.y()>=max)return 0;
            var at=new BlockPos(p.x(),p.y(),p.z());
            var state=world.state(at);
            if(state.isEmpty()){complete=false;return 0;}
            if(complete)plan.load(at); // native spawn_state -> collision_state, x/z ordering retained
            return state.getAsInt();
        }
    }
    static boolean tick(int state,BlockPos pos,TicketedStockLevel level,LivePlayWorld world,boolean sky,
                        RandomGenerator random)throws IOException{
        var kind=kind(state);
        if(kind==null||!(random instanceof StockLevelRandom owner)||!world.stablePassiveSupport()
                ||!ChunkProperties.vanilla26_4_1().ticking(state))return false;
        var column=new ChunkPos(pos.x()>>4,pos.z()>>4);
        long stamp=level.fullResidencyOrder(column);var held=level.editable(column);
        if(stamp==0||held.isEmpty()||world.state(pos).orElse(-1)!=state)return false;
        var reads=new Reads(level,world,held.get().world());
        var at=new calcite.world.BlockPos(pos.x(),pos.y(),pos.z());
        var old=owner.snapshot();var trial=WorldgenRandom.Legacy.fromState(old);
        // Native raw_brightness(pos,0) asks sky then block-light. These
        // are separate light-data reads, not FULL chunk cache receipts.
        IntSupplier brightness=()->Math.max(sky?level.light(pos,true):0,level.light(pos,false));
        List<VanillaColumnTick.Edit> edits;
        switch(kind){
            case CROP -> {
                int next=VanillaRandomBlockTick.cropNext(state,at,reads,brightness,trial::nextInt);
                edits=next==state?List.of():List.of(new VanillaColumnTick.Edit(at,next,2));
            }
            case STEM -> edits=VanillaStemTick.tick(state,at,reads,brightness,trial);
            case PITCHER -> edits=VanillaPitcherTick.tick(state,at,reads,brightness,
                    ()->pos.y()+1>=reads.min&&pos.y()+1<reads.max,trial);
            default -> throw new AssertionError(kind);
        }
        // A dark/skip-only branch reads no chunk through growth_speed.
        // Reuse the already-exact scalar prefix without touching the
        // resident cache or committing the speculative draw.
        if(!reads.complete||reads.plan.empty()||!world.stablePassiveSupport()
                ||level.fullResidencyOrder(column)!=stamp||world.state(pos).orElse(-1)!=state)return false;
        // The complete selected positive source may reference a fruit in
        // another already-held column or the pitcher's upper block.
        // Never make a partial admission; preflight the existing editor.
        for(var e:edits){
            var p=e.pos();var target=new BlockPos(p.x(),p.y(),p.z());
            var targetHeld=level.editable(new ChunkPos(p.x()>>4,p.z()>>4));
            if(targetHeld.isEmpty()||world.state(target).isEmpty()||
                    !LiveChunkEditor.canReplace(targetHeld.get(),p,e.state()))return false;
        }
        if(!level.acceptResidentReads(reads.plan))return false;
        owner.commitCropState(old,trial.snapshot());
        // Native checks/sets fruit then stem, lower pitcher then upper.
        // Writer and nested shape callbacks remain on their existing
        // owner; a refused first setter stops the second just as before.
        for(var e:edits){
            var p=e.pos();
            if(world.replace(new BlockPos(p.x(),p.y(),p.z()),e.state(),e.flags()).isEmpty())break;
        }
        return true;
    }
    private LiveStockCropTicks(){}
}
