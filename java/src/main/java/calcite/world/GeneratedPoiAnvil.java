package calcite.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Publish a generated POI section only when its Anvil slot is absent. */
final class GeneratedPoiAnvil {
    private final Path directory;
    GeneratedPoiAnvil(Path directory){this.directory=Objects.requireNonNull(directory);}
    boolean initializeIfAbsent(ChunkPos pos,int minSection,int sectionCount,List<PoiChunkData.Record> records,
                               int timestamp,Runnable beginWrite)throws IOException {
        var bySection=new HashMap<Integer,List<PoiChunkData.Record>>();
        for(var record:records) {
            int y=record.y()>>4;
            if(record.x()>>4!=pos.x()||record.z()>>4!=pos.z()||y<minSection||y>=minSection+sectionCount)
                throw new IOException("generated POI lies outside its column");
            bySection.computeIfAbsent(y,unused->new ArrayList<>()).add(record);
        }
        var sections=new HashMap<Integer,PoiChunkData.Section>();
        for(var entry:bySection.entrySet())
            sections.put(entry.getKey(),PoiChunkData.generatedSection(entry.getValue()));
        var chunk=new PoiChunkData.Chunk(minSection,sectionCount,sections);
        byte[] bytes=ChunkSidecarNbt.write(PoiChunkData.writeCurrent(chunk));
        try(var region=AnvilRegionFile.open(directory,pos.regionX(),pos.regionZ(),true)){
            if(!region.diagnostics().isEmpty())throw new IOException("unsafe POI region header");
            if(region.hasChunk(pos))return false;
            beginWrite.run();
            region.write(pos,bytes,AnvilCompression.DEFLATE,timestamp);
            return true;
        }
    }
}
