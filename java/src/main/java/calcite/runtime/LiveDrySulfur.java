package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Native PotentSulfurBlock.validBlockState, dry above-cell branch only.
 * No geyser activation, countdown mutation, wet or entity ticker. */
final class LiveDrySulfur {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int TYPE=R.blockTypeId("minecraft:potent_sulfur");
    private static final int DRY=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:potent_sulfur"),
            "properties",new CompoundTag(Map.of("potent_sulfur_state",new StringTag("dry"))))));
    /** Ordinary inert dry cover; no dynamic or block-entity geometry is
     * borrowed by this source. Slab/stair contained water is checked separately. */
    private static final Set<Integer> COVER=types("air","cave_air","void_air","stone","granite","diorite","andesite",
            "deepslate","tuff","calcite","sulfur","polished_sulfur","basalt","smooth_basalt","blackstone",
            "obsidian","netherrack","packed_ice","glass","stone_slab","stone_stairs");
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    LiveDrySulfur(LivePlayWorld world,LiveFluidWorld fluids){this.world=world;this.fluids=fluids;}
    private static Set<Integer> types(String... names){
        var out=new HashSet<Integer>();
        for(String name:names){
            int id=R.blockTypeId("minecraft:"+name);
            if(id<0)throw new IllegalStateException("missing stock sulfur cover "+name);
            out.add(id);
        }
        return Set.copyOf(out);
    }
    static boolean handles(int s){return s>=0&&s<R.blockStates().size()&&R.blockType(s)==TYPE;}
    static int next(int state,int above,boolean dry){
        return handles(state)&&above>=0&&above<R.blockStates().size()&&dry&&COVER.contains(R.blockType(above))?DRY:-1;
    }
    static boolean intact(BlockPos p,CompoundTag row){
        var f=row.children();
        var required=Set.of("id","x","y","z","countdown");
        if(!f.keySet().equals(required)){
            var packed=new HashSet<String>(required);packed.add("keepPacked");
            if(!f.keySet().equals(packed)||!new ByteTag((byte)0).equals(f.get("keepPacked")))return false;
        }
        return new StringTag("minecraft:potent_sulfur").equals(f.get("id"))
                &&new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))
                &&new IntTag(p.z()).equals(f.get("z"))&&f.get("countdown") instanceof IntTag;
    }
    /** Any neighbor notification reads the actual held above cell only.
     * The dry native branch returns before reading below or resetting the
     * countdown. Its same-kind dry write keeps the old block entity. */
    void shape(BlockPos pos,int state,int flags){
        if(world.state(pos).orElse(-1)!=state)return;
        var top=pos.offset(0,1,0);int above=world.state(top).orElse(-1);
        if(above<0||fluids.staticSolid(above)<0||world.blockEntity(top).isPresent())return;
        int after=next(state,above,fluids.liquid(above).id()==0);
        if(after<0||after==state)return;
        var row=world.blockEntity(pos);
        if(row.isEmpty()||!intact(pos,row.get())||!world.uniqueBlockEntity(pos,row.get()))return;
        try{world.replace(pos,after,flags&2);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
}
