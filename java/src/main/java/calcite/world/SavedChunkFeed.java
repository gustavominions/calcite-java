package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only source of Play packets for existing, fully generated, already lit 26.4.1 chunks.
 * Bounds and data-pack registries are caller-controlled; new generation and relighting are
 * deliberately not inferred from missing or incompatible save data.
 */
public final class SavedChunkFeed {
    public record Dimension(int minY, int sections, boolean hasSky) {
        public Dimension {
            if ((minY & 15) != 0 || minY < -2032 || sections < 1 || sections > 254 || minY + 16 * sections > 2032)
                throw new IllegalArgumentException("invalid dimension range");
        }
        int minSection() { return minY >> 4; }
        public int maxY() { return minY + 16 * sections; }
    }

    /** The session/world decides the entity's public update tag; raw save NBT is never sent. */
    @FunctionalInterface
    public interface BlockEntityProjection {
        Optional<ChunkPacket.BlockEntity> forClient(ChunkPos chunk, CompoundTag persisted) throws IOException;
    }

    private final Path regionFolder;
    private final Dimension dimension;
    private final ChunkProperties properties;
    private final ChunkSectionNbt.Registry blocks, biomes;
    private final BlockEntityProjection projection;

    public SavedChunkFeed(Path regionFolder, Dimension dimension, ChunkProperties properties,
                          ChunkSectionNbt.Registry blocks, ChunkSectionNbt.Registry biomes, BlockEntityProjection projection) {
        this.regionFolder = Objects.requireNonNull(regionFolder, "regionFolder");
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.biomes = Objects.requireNonNull(biomes, "biomes");
        this.projection = Objects.requireNonNull(projection, "projection");
        if (blocks.size() != properties.stateCount() || biomes.size() != properties.biomeCount())
            throw new IllegalArgumentException("chunk registries do not match properties");
    }

    public static SavedChunkFeed vanilla(Path regionFolder, Dimension dimension, BlockEntityProjection projection) {
        var names = VanillaWorldRegistries.v26_4_1();
        return new SavedChunkFeed(regionFolder, dimension, ChunkProperties.vanilla26_4_1(), names.blockStates(), names.biomes(), projection);
    }

    public Optional<ChunkPacket> read(ChunkPos position) throws IOException {
        return readLoaded(position, false).map(LoadedChunk::packet);
    }

    Dimension dimension() { return dimension; }

    boolean usesVanillaRegistries() {
        var vanilla = VanillaWorldRegistries.v26_4_1();
        return properties == ChunkProperties.vanilla26_4_1()
                && blocks == vanilla.blockStates() && biomes == vanilla.biomes();
    }

    public record LoadedChunk(ChunkPos position, WorldChunk world, List<NibbleLayer> sky, List<NibbleLayer> block,
                       List<ChunkPacket.BlockEntity> projected, Set<BlockPos> entityPositions,
                       ChunkNbtDocument originalDocument, String sourceDigest) {
        public LoadedChunk {
            sky = Collections.unmodifiableList(new ArrayList<>(sky)); // null marks absent light
            block = Collections.unmodifiableList(new ArrayList<>(block));
            projected = List.copyOf(projected);
            entityPositions = Set.copyOf(entityPositions);
        }
        public ChunkPacket packet() { return ChunkPacket.fromWorld(position, world, ChunkPacket.Light.fromLayers(sky, block), projected); }
    }

    /** Decode a stock document into a mutable, owner-confined column. */
    public static LoadedChunk decodeStock(ChunkNbtDocument document,Dimension dimension)throws IOException {
        return vanilla(Path.of("."),dimension,FreshStockLighting::project).decode(document,null);
    }

    /**
     * Decode a FULL column for the live light owner. An absent or zero isLightOn
     * requires relighting before the packet is used.
     */
    public static LoadedChunk decodeStockForLighting(ChunkNbtDocument document, Dimension dimension) throws IOException {
        return vanilla(Path.of("."), dimension, FreshStockLighting::project).decode(document, null, true);
    }

    /** Decode a packet snapshot for admission to the live light owner only. */
    public ChunkPacket fromDocumentForLighting(ChunkNbtDocument document) throws IOException {
        return decode(document, null, true).packet();
    }

    Optional<LoadedChunk> readLoaded(ChunkPos position) throws IOException {
        return readLoaded(position, true);
    }

    private Optional<LoadedChunk> readLoaded(ChunkPos position, boolean rememberDigest) throws IOException {
        AnvilRegionFile file;
        try { file = AnvilRegionFile.openReadOnly(regionFolder, position.regionX(), position.regionZ()); }
        catch (NoSuchFileException missingRegion) { return Optional.empty(); }
        try (file) {
            return readLoaded(position, file, rememberDigest);
        }
    }

    Optional<LoadedChunk> readLoaded(ChunkPos position, AnvilRegionFile file) throws IOException {
        return file == null ? Optional.empty() : readLoaded(position, file, true);
    }

    private Optional<LoadedChunk> readLoaded(ChunkPos position, AnvilRegionFile file, boolean rememberDigest) throws IOException {
        var bytes = file.read(position);
        if (bytes.isEmpty()) return Optional.empty();
        var document = ChunkNbtDocument.read(bytes.get());
        if (!document.position().equals(position)) throw new IOException("chunk position does not match its Anvil slot");
        return Optional.of(decode(document, rememberDigest ? SavedWorldWritePlan.digest(bytes.get()) : null));
    }

    public ChunkPacket fromDocument(ChunkNbtDocument document) throws IOException { return decode(document, null).packet(); }

    private LoadedChunk decode(ChunkNbtDocument document, String sourceDigest) throws IOException {
        return decode(document, sourceDigest, false);
    }

    private LoadedChunk decode(ChunkNbtDocument document, String sourceDigest, boolean allowUnlit) throws IOException {
        try {
            var root = document.tag().children();
            if (!(root.get("DataVersion") instanceof IntTag version) || version.value() != ChunkNbtDocument.DATA_VERSION_26_4_1)
                throw new IOException("chunk requires the exact 26.4.1 save version");
            String status = document.status().orElse("");
            if (!status.equals("minecraft:full") && !status.equals("full")) throw new IOException("chunk is not full");
            var lightFlag = root.get("isLightOn");
            if (lightFlag != null && !(lightFlag instanceof ByteTag))
                throw new IOException("invalid chunk light flag");
            if (!allowUnlit && (!(lightFlag instanceof ByteTag lit) || lit.value() == 0))
                throw new IOException("chunk requires relighting");
            if (!(root.get("yPos") instanceof IntTag bottom) || bottom.value() != dimension.minSection())
                throw new IOException("chunk dimension bottom differs");
            var world = new WorldChunk(dimension.minY, dimension.sections, properties);
            var sky = new ArrayList<>(Collections.<NibbleLayer>nCopies(dimension.hasSky ? dimension.sections + 2 : 0, null));
            var block = new ArrayList<>(Collections.<NibbleLayer>nCopies(dimension.sections + 2, null));
            var seen = new HashSet<Integer>();
            var sections = document.sections();
            boolean localOwned = usesOnlyLocalPalettes(sections);
            for (ChunkSectionNbt section : sections) {
                int relative = section.y() - dimension.minSection();
                if (!seen.add(relative)) throw new IOException("duplicate saved chunk section y=" + section.y());
                if (relative >= -1 && relative <= dimension.sections) {
                    block.set(relative + 1, section.light(false).orElse(null));
                    if (dimension.hasSky) sky.set(relative + 1, section.light(true).orElse(null));
                }
                if (relative >= 0 && relative < dimension.sections) {
                    RuntimePalette states = section.palette(RuntimePalette.Kind.BLOCK_STATES, blocks, localOwned).orElse(null);
                    RuntimePalette bi = section.palette(RuntimePalette.Kind.BIOMES, biomes, localOwned).orElse(null);
                    world.restoreSection(section.y() * 16, states, bi);
                }
            }
            var required = EnumSet.of(WorldChunk.Heightmap.WORLD_SURFACE, WorldChunk.Heightmap.MOTION_BLOCKING,
                    WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES, WorldChunk.Heightmap.OCEAN_FLOOR);
            if (root.get("Heightmaps") instanceof CompoundTag saved) {
                for (WorldChunk.Heightmap kind : List.copyOf(required)) {
                    if (saved.children().get(kind.name()) instanceof LongArrayTag data) {
                        try {
                            if (localOwned) world.setOwnedHeightWords(kind, data.value());
                            else world.setHeightWords(kind, data.value());
                            required.remove(kind);
                        } catch (IllegalArgumentException invalid) {
                            // As ChunkAccess.setHeightmap, malformed heightmaps are not retained.
                        }
                    }
                }
            }
            world.primeHeightmaps(required);
            var pos = document.position();
            var positions = new HashSet<BlockPos>();
            var projected = entities(pos, root.get("block_entities"), positions);
            return new LoadedChunk(pos, world, sky, block, projected, positions, document, sourceDigest);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("invalid 26.4.1 chunk data", malformed);
        }
    }

    /** Stay on the original load path for columns using global state or biome IDs. */
    private boolean usesOnlyLocalPalettes(List<ChunkSectionNbt> sections) {
        for (var section : sections) {
            int relative = section.y() - dimension.minSection();
            if (relative >= 0 && relative < dimension.sections
                    && (section.usesGlobalDiskPalette(RuntimePalette.Kind.BLOCK_STATES)
                        || section.usesGlobalDiskPalette(RuntimePalette.Kind.BIOMES)))
                return false;
        }
        return true;
    }

    private List<ChunkPacket.BlockEntity> entities(ChunkPos pos, Tag blockEntities, Set<BlockPos> positions) throws IOException {
        if (!(blockEntities instanceof ListTag list) || list.elements().isEmpty()) return List.of();
        var out = new ArrayList<ChunkPacket.BlockEntity>();
        for (Tag item : list.elements()) {
            if (!(item instanceof CompoundTag entity)) continue;
            var tags = entity.children();
            if (!(tags.get("x") instanceof IntTag x) || !(tags.get("y") instanceof IntTag y)
                    || !(tags.get("z") instanceof IntTag z)) continue;
            if ((x.value() >> 4) != pos.x() || (z.value() >> 4) != pos.z()
                    || y.value() < dimension.minY || y.value() >= dimension.maxY()) continue;
            positions.add(new BlockPos(x.value(), y.value(), z.value()));
            var projected = projection.forClient(pos, entity);
            if (projected.isPresent()) {
                var sent = projected.get();
                if (sent.y() != y.value() || sent.x() != (x.value() & 15) || sent.z() != (z.value() & 15))
                    throw new IOException("projection changed block entity position");
                out.add(sent);
            }
        }
        return List.copyOf(out);
    }
}
