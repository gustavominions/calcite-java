package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

public final class SavedChunkFeedOwnershipTest {
    private static final SavedChunkFeed.Dimension BOUNDS = new SavedChunkFeed.Dimension(-64,1,true);
    private static final WorldChunk.Heightmap SURFACE = WorldChunk.Heightmap.WORLD_SURFACE;

    public static void main(String[] args) throws Exception {
        var names = VanillaWorldRegistries.v26_4_1();
        var blockRegistry = names.blockStates();
        var biomeRegistry = names.biomes();
        int stone=blockRegistry.decode(new StringTag("minecraft:stone"));
        int plains=biomeRegistry.decode(new StringTag("minecraft:plains"));
        int desert=biomeRegistry.decode(new StringTag("minecraft:desert"));
        var block=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),0);
        var biome=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeRegistry.size(),plains);
        block.set(2,3,6,stone); biome.set(3,4,7,desert);
        var uniformLight=new NibbleLayer(15);
        var section=ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry,block)
                .withPalette(RuntimePalette.Kind.BIOMES,biomeRegistry,biome)
                .withLight(true,uniformLight).withLight(false,NibbleLayer.fromBytes(new byte[2048]));
        require(!section.usesGlobalDiskPalette(RuntimePalette.Kind.BLOCK_STATES), "local palette took global path");
        var heights=new BitStorage(5,256);
        heights.set(6*16+2,7);
        var document=document(section,heights);
        byte[] original=document.bytes();
        var ownerA=SavedChunkFeed.decodeStock(document,BOUNDS);
        var ownerB=SavedChunkFeed.decodeStock(document,BOUNDS);
        require(ownerA.world().height(SURFACE,2,6)==-57, "valid saved heightmap was changed");
        require(ownerA.world().block(2,-61,6)==stone && ownerA.world().biome(3,-60,7)==desert,"disk palettes are wrong");
        require(!ownerA.block().get(1).isEmpty(), "explicit zero light discarded");
        var published=ownerB.packet().encode();
        ownerA.world().setBlock(2,-61,6,0);
        ownerA.world().setBiome(3,-60,7,plains);
        ownerA.sky().get(1).set(0,7);
        require(Arrays.equals(document.bytes(),original), "mutable owner aliased saved NBT");
        require(Arrays.equals(published,ownerB.packet().encode()), "two owners share mutable disk storage");
        require(ownerB.sky().get(1).get(0)==15, "two owners shared saved lighting");

        // Out-of-range heightmap entry: parser must discard this map and then accurately prime from blocks.
        var invalidHeight=new BitStorage(5,256);
        invalidHeight.set(0,31);
        var recovered=SavedChunkFeed.decodeStock(document(section,invalidHeight),BOUNDS);
        require(recovered.world().height(SURFACE,2,6)==-60, "fallback heightmap did not prime");
        try {
            ownerB.world().setHeightWords(SURFACE,invalidHeight.words());
            throw new AssertionError("public heightmap accepted out of range");
        } catch(IllegalArgumentException expected) {
            require("heightmap entry outside dimension".equals(expected.getMessage()), "heightmap diagnostic changed");
        }
        long[] caller=heights.words();
        ownerB.world().setHeightWords(SURFACE,caller);
        Arrays.fill(caller,-1);
        require(ownerB.world().height(SURFACE,2,6)==-57, "public heightmap words became aliased");

        var encoded = (CompoundTag)section.tag().children().get("block_states");
        var broken = new LinkedHashMap<>(encoded.children());
        for (long[] words : List.of(new long[2], new long[256])) {
            boolean badLength=words.length<256;
            words[0]=15;
            broken.put("data",new LongArrayTag(words));
            var container=new LinkedHashMap<>(section.tag().children());
            container.put("block_states",new CompoundTag(broken));
            try {
                SavedChunkFeed.decodeStock(document(new ChunkSectionNbt(new CompoundTag(container)),heights),BOUNDS);
                throw new AssertionError("invalid stored block palette accepted");
            } catch(IOException expected) {
                require(expected.getMessage().equals("invalid 26.4.1 chunk data"), "disk block error changed");
                String diagnostic=expected.getCause().getMessage();
                require(diagnostic.equals(badLength
                        ? "Failed to read PalettedContainer: Invalid length given for storage, got: 2 but expected: 256"
                        : "value 0 is palette index 15, past the palette's end"),"palette diagnostic: "+diagnostic);
            }
        }
        var global=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),0);
        for (int i=1;i<301;i++) global.set(i,i);
        var globalSection=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry,global);
        require(globalSection.usesGlobalDiskPalette(RuntimePalette.Kind.BLOCK_STATES), "global palette took local path");
        var globalOwner=SavedChunkFeed.decodeStock(document(globalSection,invalidHeight),BOUNDS);
        require(globalOwner.world().block(299&15,-64+(299>>>8),(299>>>4)&15)==299,
                "global fallback remap differed");
        require(globalOwner.world().height(SURFACE,1,0)>-64,"global fallback did not rebuild invalid heightmap");

        var publicSnapshot=block.pack();
        byte[] packWitness=RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),publicSnapshot).wire();
        var unpacked=RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),publicSnapshot);
        unpacked.set(2,3,6,0);
        require(Arrays.equals(packWitness,RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),publicSnapshot).wire()),
                "public disk data no longer a detached snapshot");
        System.out.println("SavedChunkFeedOwnershipTest: exact valid/invalid palettes, owned lighting and independent mutable worlds");
    }

    private static ChunkNbtDocument document(ChunkSectionNbt section,BitStorage height) throws IOException {
        var d=ChunkNbtDocument.createFull(new ChunkPos(2,-7),-4).withSection(section);
        var root=new LinkedHashMap<>(d.tag().children());
        root.put("isLightOn",new ByteTag((byte)1));
        root.put("Heightmaps",new CompoundTag(Map.of(SURFACE.name(),new LongArrayTag(height.words()))));
        return ChunkNbtDocument.read(d.withTag(new CompoundTag(root)).bytes());
    }
    private static void require(boolean ok,String reason) {if(!ok)throw new AssertionError(reason);}
}
