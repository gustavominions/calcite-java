package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.LightSectionTopology.Section;

/** Structural reconciliation and pending payload publication are distinct. */
public final class LightPublicationWorkTest {
    public static void main(String[] args){
        var center=new ChunkPos(0,0);
        var section=new Section(0,0,0);
        var p=new BlockPos(8,8,8);
        var block=new BlockLightLayerStore();
        require(!block.hasInconsistencies()&&!block.hasPendingPublication(),"fresh block store has working state");
        block.updateSectionStatus(section,false);
        require(block.hasInconsistencies()&&block.hasPendingPublication(),"new topology not scheduled");
        block.publish();
        block.setStoredLevel(p,9);
        require(!block.hasInconsistencies()&&block.hasPendingPublication(),
                "voxel write is a pending publication, not native topology inconsistency");
        require(block.visibleLevel(p)==0,"voxel edit reached visible state before publication");
        var written=block.publish();
        require(written.changed().contains(section)&&written.notificationTargets().contains(section)
                &&block.visibleLevel(p)==9&&!block.hasPendingPublication(),"payload publication stranded");

        var sky=new SkyLightLayerStore();
        sky.updateSectionStatus(section,false);sky.publish();
        sky.setStoredLevel(p,7);
        require(!sky.hasInconsistencies()&&sky.hasPendingPublication()&&sky.visibleLevel(p)==0,
                "sky voxel write confused with membership");
        require(sky.publish().changed().contains(section)&&sky.visibleLevel(p)==7&&!sky.hasPendingPublication(),
                "sky write stranded");

        // Actual persistent sky engine: enabling a column pre-fills its
        // already allocated upper plane. With no queued source changes, the
        // dirty payload alone has to keep the light worker runnable.
        var states=LightStates.vanilla26_4_1();
        var terrain=new WorldChunk(0,1,ChunkProperties.vanilla26_4_1());
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)terrain.setBlock(x,0,z,stone);
        var sources=new SkyLightSources(terrain,states);sources.fillFrom();
        var engine=new PersistentSkyLight(states,(x,y,z)->0,c->c.equals(center)?sources:null);
        engine.updateSectionStatus(section,false);
        engine.runLightUpdates();
        var upper=new BlockPos(8,16,8);
        require(!engine.hasLightWork()&&engine.lightValue(upper)==0,"fixture not settled and dark");
        engine.setLightEnabled(center,true);
        require(engine.hasLightWork()&&engine.lightValue(upper)==0,"dirty prefill not kept pending");
        engine.runLightUpdates();
        require(!engine.hasLightWork()&&engine.lightValue(upper)==15,"persistent sky scheduler stranded pure prefill");
        System.out.println("LightPublicationWorkTest: exact structural/payload bit distinction and live sky prefill-only scheduling");
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
