package calcite.world;

import calcite.world.LightSectionTopology.Section;

/** CAL-3084: a cancelled withdrawal cannot mark a later ordinary removal. */
public final class SaveOnlyLayerLifecycleTest {
    public static void main(String[] args){
        var layers=new BlockLightLayerStore();
        var stay=new ChunkPos(0,0);var gone=new ChunkPos(1,0);
        var source=new Section(1,4,0);var shared=new Section(0,4,0);
        var sample=new BlockPos(15,72,8);
        layers.setHere(stay,true);layers.setHere(gone,true);
        layers.updateSectionStatus(source,false);
        layers.setStoredLevel(sample,14);
        layers.publish();
        layers.setHere(gone,false);
        layers.updateSectionStatus(source,true,true);
        // The same batch reinstates the source, cancelling pending removal.
        layers.setHere(gone,true);
        layers.updateSectionStatus(source,false);
        layers.publish();
        require(layers.dataForPacket(shared).orElseThrow().get(15,8,8)==14,"cancelled withdrawal changed light");
        layers.updateSectionStatus(source,true); // then a real ordinary removal
        layers.publish();
        require(layers.dataForSave(shared).isEmpty(),"cancelled withdrawal marked subsequent ordinary removal");

        layers.updateSectionStatus(source,false);
        layers.setStoredLevel(sample,14);
        layers.publish();
        layers.setHere(gone,false);
        layers.updateSectionStatus(source,true,true);
        layers.publish();
        require(layers.dataForPacket(shared).isEmpty(),"save-only layer used for packet");
        require(layers.visibleLevel(sample)==0,"save-only layer used for active light");
        require(layers.dataForSave(shared).orElseThrow().get(15,8,8)==14,"withdrawal data not saved");
        require(layers.dataForSave(new Section(0,3,0)).isEmpty(),"empty layer was retained");
        layers.setHere(stay,false);
        require(layers.dataForSave(shared).isEmpty()&&!layers.hasSaveOnly(),"departed owner leaked saved-only layer");
        System.out.println("Save-only layer lifecycle: cancelled withdrawal, later ordinary removal, empty-layer rule, packet isolation and owner removal.");
    }
    private static void require(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
}
