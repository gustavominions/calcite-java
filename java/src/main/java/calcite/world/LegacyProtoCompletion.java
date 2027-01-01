package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Admission and lossless metadata handoff for a supported below-zero protochunk. */
final class LegacyProtoCompletion {
    private LegacyProtoCompletion() {}
    private static final Set<String> STAGES=Set.of("structure_starts","structure_references","noise_biomes",
            "biomes","terrain","features","initialize_light","light","spawn","full");

    private static String path(Tag tag) {
        if(!(tag instanceof StringTag s))return "";
        String value=s.value();
        if(value.startsWith("minecraft:"))return value.substring(10);
        return value.indexOf(':')<0?value:"";
    }
    static boolean hasSavedStarts(ChunkNbtDocument doc){
        var fields=doc.tag().children();
        if(STAGES.contains(path(fields.get("status"))))return true;
        if(!"empty".equals(path(fields.get("status")))||!(fields.get("retrogen") instanceof CompoundTag retro))return false;
        var parsed=ChunkNbtSnapshot.savedRetrogen(retro);
        return parsed!=null&&parsed.children().get("has_below_zero_retrogen") instanceof ByteTag below&&below.value()!=0;
    }
    private static boolean emptyList(Tag tag) {
        return tag==null||tag instanceof ListTag l&&l.elements().isEmpty();
    }
    static boolean emptyStructures(Tag tag) {
        if(tag==null)return true;
        if(!(tag instanceof CompoundTag c))return false;
        for(var e:c.children().entrySet()) {
            if(!e.getKey().equals("starts")&&!e.getKey().equals("References"))return false;
            if(!(e.getValue() instanceof CompoundTag part)||!part.children().isEmpty())return false;
        }
        return true;
    }

    /** Below-zero regeneration from before terrain, for an already decorated and spawned old chunk. */
    static boolean supported(ChunkNbtDocument doc) {
        var fields=doc.tag().children();
        if(!(fields.get("DataVersion") instanceof IntTag v)||v.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!(Set.of("empty","noise_biomes").contains(path(fields.get("status"))))
                ||!(fields.get("retrogen") instanceof CompoundTag retro)
                ||!emptyList(fields.get("entities"))||!emptyStructures(fields.get("structures")))return false;
        return pastSpawnRetrogen(retro);
    }

    private static final Set<String> BEFORE_TERRAIN=Set.of("empty","structure_starts","structure_references","noise_biomes","biomes");
    private static final Set<String> ADDITIONAL_RETRO_STAGES=Set.of("structure_starts","structure_references","biomes");
    static boolean preTerrainStage(ChunkNbtDocument doc){return BEFORE_TERRAIN.contains(path(doc.tag().children().get("status")));}

    /** Historical 5013 NOISE/SURFACE targets become BIOMES and lose all
     * block containers, heightmaps and blending. 5116 preserves the below-zero
     * marker/rerun interval; 5122 cannot recreate blending for this early target.
     * This is intentionally disjoint from preserved old terrain. */
    static boolean lostTerrainRetrogenInput(ChunkNbtDocument doc,int minY,int sections){
        if(minY!=-64||sections!=24)return false;
        var f=doc.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(minY>>4).equals(f.get("yPos"))
                ||!Set.of("empty","structure_starts","structure_references","noise_biomes").contains(path(f.get("status")))
                ||!new ByteTag((byte)0).equals(f.get("isLightOn"))
                ||!emptyStructures(f.get("structures"))||!emptyList(f.get("entities"))||!emptyList(f.get("block_entities"))
                ||!emptyList(f.get("block_ticks"))||!emptyList(f.get("fluid_ticks"))||SavedPostProcessing.hasMarks(doc)
                ||!(f.get("sections") instanceof ListTag rows)||rows.elementType()!=10&&!rows.elements().isEmpty()
                ||!(f.get("retrogen") instanceof CompoundTag r)
                ||!path(r.children().get("target_status")).equals("biomes")
                ||!retrogenTarget(r).equals("biomes"))return false;
        for(String key:List.of("blending_data","Heightmaps","UpgradeData","below_zero_retrogen","carving_mask"))
            if(f.containsKey(key))return false;
        var raw=r.children();
        if(!new ByteTag((byte)1).equals(raw.get("has_below_zero_retrogen"))
                ||!(raw.get("statuses_to_rerun") instanceof ListTag stages)||stages.elementType()!=8
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(raw.keySet()))
            return false;
        for(var stage:stages.elements())if(!Set.of("structure_starts","structure_references","noise_biomes","biomes").contains(path(stage)))return false;
        if(raw.containsKey("missing_bedrock")&&(!(raw.get("missing_bedrock") instanceof LongArrayTag words)
                ||words.value().length>4))return false;
        var seen=new HashSet<Integer>();
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        try{
            for(var sec:doc.sections()){
                if(sec.y()<(minY>>4)||sec.y()>=(minY>>4)+sections||!seen.add(sec.y()))return false;
                for(String key:List.of("block_states","BlockLight","SkyLight"))
                    if(sec.tag().children().containsKey(key))return false;
                sec.validatePalette(RuntimePalette.Kind.NOISE_BIOMES,registry);
                sec.validatePalette(RuntimePalette.Kind.BIOMES,registry);
            }
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    /** Recognize new guarded pre-terrain inputs; the old EMPTY/NOISE_BIOMES
     * SPAWN/FULL path remains separate. The physical receipt alone is not
     * an original-mob proof when the target precedes SPAWN. */
    static boolean guardedPreTerrainInput(ChunkNbtDocument doc,int minY,int sections){
        if(minY!=-64||sections!=24)return false;
        return lostTerrainRetrogenInput(doc,minY,sections)||preservedPreTerrainInput(doc,minY,sections,false);
    }

    /** The existing EMPTY/NOISE_BIOMES SPAWN/FULL FULL fallback stays
     * unchanged. A separate complete guarded body can acquire the new
     * strict detached border receipt, never implicit neighbor writes. */
    static boolean strictLegacyBorderInput(ChunkNbtDocument doc,int minY,int sections){
        return supported(doc)&&preservedPreTerrainInput(doc,minY,sections,true);
    }

    private static boolean preservedPreTerrainInput(ChunkNbtDocument doc,int minY,int sections,boolean oldSpawn){
        return preservedPreTerrainInput(doc,minY,sections,oldSpawn,false);
    }

    // Every ordinary stock village uses an immutable jigsaw piece graph,
    // with no native Structure.afterPlace hook. Keep the existing one
    // distinct village-key gate; mixed other structures are not admitted.
    private static final Set<String> STOCK_GAP_VILLAGES=Set.of("minecraft:village_plains","minecraft:village_desert",
            "minecraft:village_savanna","minecraft:village_snowy","minecraft:village_taiga");

    static boolean stockVillageGapReferences(Set<String> names){
        return names.size()==1&&STOCK_GAP_VILLAGES.containsAll(names);
    }

    static boolean stockMineshaftGapReferences(Set<String> names){
        return names.equals(Set.of("minecraft:mineshaft"));
    }

    /** Positive reference-only gap source; this shape is not authority:
     * the exact old village or ordinary mineshaft loader and
     * actual no-placement proof is required from the generator. */
    private static boolean structuredGapReferenceSource(ChunkNbtDocument doc){
        var f=doc.tag().children();
        if(!(f.get("retrogen") instanceof CompoundTag r)||!pastFeaturesRetrogen(r)
                ||!new ByteTag((byte)1).equals(r.children().get("has_below_zero_retrogen"))
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(r.children().keySet())
                ||!structuredFields(f.get("structures")))return false;
        var structures=(CompoundTag)f.get("structures");
        return ((CompoundTag)structures.children().get("starts")).children().isEmpty()
                &&(stockVillageGapReferences(((CompoundTag)structures.children().get("References")).children().keySet())
                    ||stockMineshaftGapReferences(((CompoundTag)structures.children().get("References")).children().keySet()));
    }

    /** Native finalized FULL shape, not an admission proof. */
    static boolean finalizedFullWithoutNoise(ChunkNbtDocument doc){
        return doc!=null&&SavedTerrainColumns.full(doc)
                &&doc.sections().stream().noneMatch(sec->sec.tag().children().containsKey("noise_biomes"));
    }

    /** Exactly current ordinary native FULL read-only imposters can fill
     * the active terrain cut. The rank-expanded cut is not extra start
     * authority. No legacy or provider-owned biome source is substituted
     * for the actual native block biome palette. */
    static boolean ordinaryStructuredFullDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return finalizedFullWithoutNoise(doc)
                &&List.of("retrogen","blending_data","UpgradeData","calcite:provider_biomes")
                    .stream().noneMatch(doc.tag().children()::containsKey)
                &&structuredTerminalLightingDependency(doc,dim);
    }

    /** A native ordinary FULL read as RegionChunk.imposter_of, never
     * activated or saved back. The separate READ owner checks every BE;
     * into_imposter discards marks/ticks rather than executing post-shapes. */
    static boolean ordinaryRetainedReadShape(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        var f=doc.tag().children();
        if(doc.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1||!finalizedFullWithoutNoise(doc)||dim.minY()!=-64||dim.sections()!=24||!dim.hasSky()
                ||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(dim.minSection()).equals(f.get("yPos"))||!new ByteTag((byte)1).equals(f.get("isLightOn"))
                ||!structuredFields(f.get("structures"))||!emptyStructures(f.get("structures"))
                ||!emptyList(f.get("entities"))||!tickRows(doc)
                ||List.of("retrogen","blending_data","UpgradeData","calcite:provider_biomes","below_zero_retrogen","carving_mask")
                .stream().anyMatch(f::containsKey))return false;
        try{SavedPostProcessing.offsets(doc,dim.minY(),dim.sections());}
        catch(IllegalArgumentException bad){return false;}
        return litSections(doc,dim,true);
    }

    static boolean structuredGapPreTerrainSource(ChunkNbtDocument doc,int minY,int sections){
        return structuredGapReferenceSource(doc)&&preservedPreTerrainInput(doc,minY,sections,true,true);
    }

    /** Parked native TERRAIN has already generated the below-zero terrain.
     * Require both saved biome grids and valid WG heights; only the fenced
     * center feature step still runs. */
    static boolean structuredGapTerrainSource(ChunkNbtDocument doc,int minY,int sections){
        var f=doc.tag().children();
        if(!structuredGapReferenceSource(doc)||!parkedRetrogen(doc,minY,sections,true)
                ||!path(f.get("status")).equals("terrain")||!new ByteTag((byte)0).equals(f.get("isLightOn"))
                ||!new IntTag(minY>>4).equals(f.get("yPos"))||!canonicalReachedMetadata(doc)
                ||!(f.get("Heightmaps") instanceof CompoundTag maps)
                ||!maps.children().containsKey("WORLD_SURFACE_WG")||!maps.children().containsKey("OCEAN_FLOOR_WG"))return false;
        var reg=VanillaWorldRegistries.v26_4_1();
        var world=new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1());
        try{
            for(var entry:maps.children().entrySet()){
                if(!(entry.getValue() instanceof LongArrayTag words))return false;
                world.setHeightWords(WorldChunk.Heightmap.valueOf(entry.getKey()),words.value());
            }
            for(var section:doc.sections())if(section.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                    ||section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty())return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    static boolean structuredGapSource(ChunkNbtDocument doc,int minY,int sections){
        return structuredGapPreTerrainSource(doc,minY,sections)||structuredGapTerrainSource(doc,minY,sections);
    }

    private static boolean preservedPreTerrainInput(ChunkNbtDocument doc,int minY,int sections,boolean oldSpawn,boolean structured){
        if(minY!=-64||sections!=24)return false;
        var f=doc.tag().children();
        String stage=path(f.get("status"));
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(minY>>4).equals(f.get("yPos"))
                ||!BEFORE_TERRAIN.contains(stage)
                ||!(f.get("retrogen") instanceof CompoundTag r)
                ||!(parkedNeedsSpawnProof(doc)||(oldSpawn||ADDITIONAL_RETRO_STAGES.contains(stage))&&pastSpawnRetrogen(r))
                ||!new ByteTag((byte)0).equals(f.get("isLightOn"))
                ||(structured?!structuredFields(f.get("structures")):!emptyStructures(f.get("structures")))||!canonicalReachedMetadata(doc)
                ||!emptyList(f.get("block_ticks"))||!emptyList(f.get("fluid_ticks"))
                ||SavedPostProcessing.hasMarks(doc))return false;
        var raw=r.children();
        if(RETRO_STAGE.indexOf(retrogenTarget(r))<1
                ||!new ByteTag((byte)1).equals(raw.get("has_below_zero_retrogen"))
                ||!(raw.get("statuses_to_rerun") instanceof ListTag stages)||stages.elementType()!=8
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(raw.keySet()))
            return false;
        int target=RETRO_STAGE.indexOf(retrogenTarget(r));
        for(var rerun:stages.elements())if(!STAGES.contains(path(rerun))
                ||RETRO_STAGE.indexOf(path(rerun))>target)return false;
        if(raw.containsKey("missing_bedrock")&&(!(raw.get("missing_bedrock") instanceof LongArrayTag words)
                ||words.value().length>4))return false;
        if(!unlitDecoratedBody(doc,minY,sections))return false;
        var registry=VanillaWorldRegistries.v26_4_1();
        // Native old_chunk_of ignores sections without a block container.
        // BIOMES additionally implies real per-block biomes were generated.
        try{
            for(var sec:doc.sections())if(sec.palette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates()).isEmpty()
                    ||stage.equals("biomes")&&sec.palette(RuntimePalette.Kind.BIOMES,registry.biomes()).isEmpty())return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    /** Structure-enabled native retrogen requires a separate immutable
     * zero-start/ref receipt. This is the physical source family, not proof
     * that a structure-enabled generator is allowed to finish it. */
    static boolean zeroStructureRetrogenSource(ChunkNbtDocument doc,int minY,int sections){
        return guardedPreTerrainInput(doc,minY,sections)||strictLegacyBorderInput(doc,minY,sections)
                ||parkedRetrogen(doc,minY,sections)||reachedLegacyTerrain(doc,minY,sections)
                ||reachedLegacyDecoration(doc,minY,sections)||ordinaryDecoratedDependency(doc,minY,sections);
    }

    /** Empty-structure sources that still own terrain or an actual
     * feature pass. Already-decorated sources retain their independent
     * light owner and do not acquire this active cut. */
    static boolean activeEmptyStructureTerrainSource(ChunkNbtDocument doc,int minY,int sections){
        return guardedPreTerrainInput(doc,minY,sections)||strictLegacyBorderInput(doc,minY,sections)
                ||reachedLegacyTerrain(doc,minY,sections)
                ||path(doc.tag().children().get("status")).equals("terrain")&&parkedRetrogen(doc,minY,sections);
    }

    static boolean earlyRetrogenInput(ChunkNbtDocument doc,int minY,int sections){
        return parkedNeedsSpawnProof(doc)&&guardedPreTerrainInput(doc,minY,sections);
    }

    private static final List<String> RETRO_STAGE=List.of("biomes","terrain","features","initialize_light","light","spawn","full");
    private static String retrogenTarget(CompoundTag retro) {
        var decoded=ChunkNbtSnapshot.savedRetrogen(retro);
        if(decoded==null)return "";
        var r=decoded.children();
        String target=path(r.get("target_status"));
        if(!(r.get("has_below_zero_retrogen") instanceof ByteTag flag)||flag.value()==0
                ||RETRO_STAGE.indexOf(target)<0
                ||!(r.get("statuses_to_rerun") instanceof ListTag stages))return "";
        var seen=new HashSet<String>();
        for(var entry:stages.elements()) {
            String stage=path(entry);
            if(!STAGES.contains(stage)||!seen.add(stage))return "";
        }
        if(target.equals("biomes"))return seen.contains("biomes")?target:"";
        return seen.contains("terrain")&&(target.equals("terrain")||seen.contains("features"))?target:"";
    }
    private static boolean pastFeaturesRetrogen(CompoundTag retro) {
        return Set.of("features","initialize_light","light","spawn","full").contains(retrogenTarget(retro));
    }
    private static boolean pastSpawnRetrogen(CompoundTag retro) {
        return Set.of("spawn","full").contains(retrogenTarget(retro));
    }
    // Recognize the early raw target, not an admission receipt. Before SPAWN the
    // native initial-mob step is still due unless the existing stock seed proves empty.
    // Callers must separately validate the pre-terrain/parked physical body.
    static boolean parkedNeedsSpawnProof(ChunkNbtDocument doc){
        return doc.tag().children().get("retrogen") instanceof CompoundTag r
                &&Set.of("biomes","terrain","features","initialize_light","light").contains(path(r.children().get("target_status")));
    }
    /** Below-zero terrain generation and below-zero-only decoration are
     * distinct native flags. A TERRAIN target never finished features. */
    static boolean preFeaturesTargetRetrogen(ChunkNbtDocument doc){
        return doc.tag().children().get("retrogen") instanceof CompoundTag r
                &&new ByteTag((byte)1).equals(r.children().get("has_below_zero_retrogen"))
                &&Set.of("biomes","terrain").contains(path(r.children().get("target_status")));
    }

    static boolean initialStockSpawnEmpty(long seed,ChunkPos at){
        var random=WorldgenRandom.legacy(0);
        random.setDecorationSeed(seed,at.x()<<4,at.z()<<4);
        return random.nextFloat()>=0.1f;
    }

    /**
     * CAL-3243: a parked below-zero chunk is not a new retrogen job. The saved terrain,
     * biome inputs and pending work must survive, and the FEATURES pass must not be
     * repeated if it was already parked decorated (FEATURES or INITIALIZE_LIGHT). All supported targets imply past features;
     * targets before SPAWN additionally require the ordinary stock empty-spawn proof. This admission is intentionally only for the unlit,
     * structure/entity-free stock Overworld prefix; the cohort supplies FULL dependencies.
     */
    static boolean parkedRetrogen(ChunkNbtDocument doc,int minY,int sections) {
        return parkedRetrogen(doc,minY,sections,false);
    }

    /** Already decorated, upgrading, positive source. The owning generator
     * must still prove the physical starts/ref influence; no feature step is due. */
    static boolean structuredDecoratedRetrogenSource(ChunkNbtDocument doc,int minY,int sections){
        var f=doc.tag().children();
        if(!Set.of("features","initialize_light").contains(path(f.get("status")))
                ||!(f.get("retrogen") instanceof CompoundTag retro)||!pastFeaturesRetrogen(retro)
                ||!new ByteTag((byte)1).equals(retro.children().get("has_below_zero_retrogen"))
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(retro.children().keySet())
                ||!parkedRetrogen(doc,minY,sections,true)
                ||parkedNeedsSpawnProof(doc)&&!canonicalReachedMetadata(doc)
                ||!new ByteTag((byte)0).equals(f.get("isLightOn"))
                ||!(f.get("Heightmaps") instanceof CompoundTag maps)
                ||maps.children().size()!=WorldChunk.Heightmap.values().length)return false;
        var reg=VanillaWorldRegistries.v26_4_1();
        var world=new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1());
        try{
            for(var kind:WorldChunk.Heightmap.values()){
                if(!(maps.children().get(kind.name()) instanceof LongArrayTag words))return false;
                world.setHeightWords(kind,words.value());
            }
            for(var section:doc.sections())if(section.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                    ||section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty())return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    private static boolean parkedRetrogen(ChunkNbtDocument doc,int minY,int sections,boolean structured) {
        if(minY!=-64||sections!=24)return false;
        var f=doc.tag().children();
        if(!(f.get("DataVersion") instanceof IntTag v)||v.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!Set.of("terrain","features","initialize_light").contains(path(f.get("status")))
                ||!(f.get("retrogen") instanceof CompoundTag r)
                ||RETRO_STAGE.indexOf(retrogenTarget(r))<=RETRO_STAGE.indexOf(path(f.get("status")))
                ||(structured?emptyStructures(f.get("structures"))||!structuredFields(f.get("structures"))
                    :!emptyStructures(f.get("structures"))))return false;
        var raw=r.children();
        // A parked modern record has typed, already serialized metadata. Do not repair
        // ambiguous records at admission (the historical datafixer owns normalization).
        if(!(raw.get("has_below_zero_retrogen") instanceof ByteTag flag)||flag.value()==0
                ||!(raw.get("statuses_to_rerun") instanceof ListTag stages)||stages.elementType()!=8)
            return false;
        for(var stage:stages.elements())if(!STAGES.contains(path(stage)))return false;
        if(parkedNeedsSpawnProof(doc)&&(!new ByteTag((byte)1).equals(raw.get("has_below_zero_retrogen"))
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(raw.keySet())))
            return false;
        if(raw.containsKey("missing_bedrock")&&(!(raw.get("missing_bedrock") instanceof LongArrayTag words)
                ||words.value().length>4))return false;
        return unlitDecoratedBody(doc,minY,sections,structured&&path(f.get("status")).equals("initialize_light"));
    }

    private static boolean unlitDecoratedBody(ChunkNbtDocument doc,int minY,int sections){
        return unlitDecoratedBody(doc,minY,sections,false);
    }

    private static boolean retainedBlockEntities(ChunkNbtDocument doc,int minY,int sections,boolean allowed){
        var rows=doc.tag().children().get("block_entities");
        return emptyList(rows)||allowed&&SavedPendingBlockEntity.retainedPackedRows(doc,
                new SavedChunkFeed.Dimension(minY,sections,true),false).isPresent();
    }

    private static boolean unlitDecoratedBody(ChunkNbtDocument doc,int minY,int sections,boolean allowPacked){
        var f=doc.tag().children();
        for(String key:List.of("below_zero_retrogen","carving_mask"))if(f.containsKey(key))return false;
        if(!emptyList(f.get("entities"))||!retainedBlockEntities(doc,minY,sections,allowPacked))return false;
        if(!tickRows(doc)||!SavedPostProcessing.supported(doc,minY,sections))return false;
        if(f.containsKey("isLightOn")&&!(f.get("isLightOn") instanceof ByteTag b&&b.value()==0))return false;
        if(doc.sections().size()!=sections)return false;
        var registry=VanillaWorldRegistries.v26_4_1();
        try {
            for(int y=minY>>4;y<(minY>>4)+sections;y++){
                var sec=doc.section(y).orElseThrow();
                if(sec.tag().children().containsKey("BlockLight")||sec.tag().children().containsKey("SkyLight")
                        ||sec.palette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes()).isEmpty())return false;
                sec.validatePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates());
                sec.validatePalette(RuntimePalette.Kind.BIOMES,registry.biomes());
            }
        }catch(IllegalArgumentException|NoSuchElementException invalid){return false;}
        return true;
    }

    /** The below-zero terrain has already reached its TERRAIN target and
     * dropped its marker, but its ordinary (unrestricted) feature step is due.
     * Accept only a complete old-range unlit source with exact stock palettes
     * and the terrain's WG maps; the caller supplies the empty mob proof. */
    static boolean reachedLegacyTerrain(ChunkNbtDocument doc,int minY,int sections){
        if(minY!=-64||sections!=24||!canonicalReachedMetadata(doc))return false;
        var f=doc.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(minY>>4).equals(f.get("yPos"))||f.containsKey("retrogen")
                ||!path(f.get("status")).equals("terrain")
                ||!new ByteTag((byte)0).equals(f.get("isLightOn"))||!emptyStructures(f.get("structures"))
                ||!unlitDecoratedBody(doc,minY,sections)||!(f.get("Heightmaps") instanceof CompoundTag maps)
                ||!maps.children().containsKey("WORLD_SURFACE_WG")||!maps.children().containsKey("OCEAN_FLOOR_WG"))return false;
        var reg=VanillaWorldRegistries.v26_4_1();
        var shape=new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1());
        try{
            for(var entry:maps.children().entrySet()){
                var kind=WorldChunk.Heightmap.valueOf(entry.getKey());
                if(!(entry.getValue() instanceof LongArrayTag words))return false;
                shape.setHeightWords(kind,words.value());
            }
            for(var sec:doc.sections())if(sec.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                    ||sec.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty())return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    /** Native updateRetroGenStatus drops the marker at its target. Accept the resulting
     * fully decorated ordinary Overworld body, not arbitrary legacy upgrade work:
     * the exact old 0..255 blending range, sides-only upgrade data (or none), complete
     * unlit terrain, both biome grids and all six heightmaps. Its own stock mob step
     * still needs the same empty-seed proof as the early-target marked case. */
    static boolean reachedLegacyDecoration(ChunkNbtDocument doc,int minY,int sections){
        return canonicalReachedMetadata(doc)&&markerFreeDecoration(doc,minY,sections);
    }

    private static final CompoundTag OLD_BLEND_RANGE=new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16)));
    private static boolean canonicalReachedMetadata(ChunkNbtDocument doc){
        var f=doc.tag().children();
        if(!OLD_BLEND_RANGE.equals(f.get("blending_data")))
            return false;
        return !f.containsKey("UpgradeData")||f.get("UpgradeData") instanceof CompoundTag upgrade
                &&Set.of("Sides").equals(upgrade.children().keySet())&&upgrade.children().get("Sides") instanceof ByteTag;
    }

    /** Native saved_of also returns SAVED_DECORATED for an ordinary unlit proto.
     * This is a read-only halo receipt, not permission to promote the proto or
     * skip its original mob step. The caller must itself have finished decoration. */
    static boolean ordinaryDecoratedDependency(ChunkNbtDocument doc,int minY,int sections){
        var f=doc.tag().children();
        return !f.containsKey("blending_data")&&!f.containsKey("UpgradeData")
                &&markerFreeDecoration(doc,minY,sections);
    }

    private static boolean markerFreeDecoration(ChunkNbtDocument doc,int minY,int sections){
        return markerFreeDecoration(doc,minY,sections,false);
    }

    /** The exact old below-zero range whose decoration target has been
     * reached. The ordinary initial-mob step is still due and must be
     * proved empty by the positive stock owner. */
    static boolean structuredReachedDecorationSource(ChunkNbtDocument doc,int minY,int sections){
        return canonicalReachedMetadata(doc)&&markerFreeDecoration(doc,minY,sections,true);
    }

    private static boolean markerFreeDecoration(ChunkNbtDocument doc,int minY,int sections,boolean structured){
        if(minY!=-64||sections!=24)return false;
        var f=doc.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(minY>>4).equals(f.get("yPos"))
                ||f.containsKey("retrogen")||!Set.of("features","initialize_light").contains(path(f.get("status")))
                ||!new ByteTag((byte)0).equals(f.get("isLightOn"))||(structured?emptyStructures(f.get("structures"))||!structuredFields(f.get("structures"))
                    :!emptyStructures(f.get("structures"))))return false;
        if(!unlitDecoratedBody(doc,minY,sections,structured&&path(f.get("status")).equals("initialize_light"))||!(f.get("Heightmaps") instanceof CompoundTag maps)
                ||maps.children().size()!=WorldChunk.Heightmap.values().length)return false;
        var registry=VanillaWorldRegistries.v26_4_1();
        var shape=new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1());
        try {
            for(var kind:WorldChunk.Heightmap.values()){
                if(!(maps.children().get(kind.name()) instanceof LongArrayTag words))return false;
                shape.setHeightWords(kind,words.value());
            }
            for(var sec:doc.sections())if(sec.palette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates()).isEmpty()
                    ||sec.palette(RuntimePalette.Kind.BIOMES,registry.biomes()).isEmpty())return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    /** Native parked_data: decorated but not lit yet. A LIGHT target is still
     * ahead of INITIALIZE_LIGHT, but needs the stock empty original-mob proof.
     * At a reached FEATURES or INITIALIZE_LIGHT target, retire the marker only
     * if the resulting ordinary legacy decoration is itself cold-admissible. */
    static Optional<ChunkNbtDocument> parkAtInitializeLight(ChunkNbtDocument source,
                    FreshStockDecoration.Column body,SavedChunkFeed.Dimension dim,boolean emptySpawnProof,boolean strictLegacyBorder){
        return parkAtInitializeLight(source,body,dim,emptySpawnProof,strictLegacyBorder,null);
    }

    static Optional<ChunkNbtDocument> parkStructuredGapAtInitializeLight(ChunkNbtDocument source,
                    FreshStockDecoration.Column body,SavedChunkFeed.Dimension dim,FreshWorldTerrain.StructureProof proof){
        if(proof==null||!proof.activeGap()||proof.gapKind()!=FreshWorldTerrain.GapKind.VILLAGE||!proof.position().equals(source.position())
                ||!proof.structures().equals(source.tag().children().get("structures"))
                ||!structuredGapSource(source,dim.minY(),dim.sections()))return Optional.empty();
        return parkAtInitializeLight(source,body,dim,initialStockSpawnEmpty(proof.seed(),source.position()),false,proof);
    }

    private static Optional<ChunkNbtDocument> parkAtInitializeLight(ChunkNbtDocument source,
                    FreshStockDecoration.Column body,SavedChunkFeed.Dimension dim,boolean emptySpawnProof,
                    boolean strictLegacyBorder,FreshWorldTerrain.StructureProof gapProof){
        var fields=new LinkedHashMap<>(source.tag().children());
        boolean lostTerrain=dim.hasSky()&&lostTerrainRetrogenInput(source,dim.minY(),dim.sections());
        boolean preTerrain=dim.hasSky()&&(guardedPreTerrainInput(source,dim.minY(),dim.sections())
                ||strictLegacyBorder&&strictLegacyBorderInput(source,dim.minY(),dim.sections()))
                &&(!parkedNeedsSpawnProof(source)||emptySpawnProof);
        boolean reachedTerrain=dim.hasSky()&&reachedLegacyTerrain(source,dim.minY(),dim.sections())&&emptySpawnProof;
        if(!(preTerrain||reachedTerrain||gapProof!=null||parkedRetrogen(source,dim.minY(),dim.sections())
                &&Set.of("features","terrain").contains(path(fields.get("status"))))
                ||parkedNeedsSpawnProof(source)&&!emptySpawnProof
                ||!body.entities().isEmpty()||!body.blockEntities().isEmpty()||!body.pois().isEmpty()
                ||!emptyStructures(body.structures())||!source.position().equals(body.terrain().position()))
            return Optional.empty();
        var terrain=body.terrain();var world=terrain.column();
        if(world.minY()!=dim.minY()||world.sectionCount()!=dim.sections())return Optional.empty();
        boolean reached=reachedTerrain||RETRO_STAGE.indexOf(retrogenTarget((CompoundTag)fields.get("retrogen")))
                <=RETRO_STAGE.indexOf("initialize_light");
        fields.put("status",new StringTag("minecraft:initialize_light"));
        if(reached)fields.remove("retrogen");
        var sections=new ArrayList<Tag>(dim.sections());
        for(int y=dim.minY()>>4;y<(dim.minY()>>4)+dim.sections();y++){
            var generated=terrain.storageSection(y,GeneratedBlockRegistry.stock(),true);
            var prior=source.section(y).orElse(null);
            if(prior==null&&!lostTerrain)return Optional.empty();
            // Copy unknown section data but replace the three generated palettes.
            var section=new LinkedHashMap<String,Tag>(prior==null?Map.of():prior.tag().children());
            section.putAll(generated.tag().children()); sections.add(new CompoundTag(section));
        }
        fields.put("sections",new ListTag(10,sections));
        var post=new ArrayList<Tag>();
        for(var offsets:terrain.postProcessing()){
            var values=new ArrayList<Tag>();
            for(int offset:offsets)values.add(new ShortTag((short)offset));
            post.add(new ListTag(values.isEmpty()?0:2,values));
        }
        fields.put("PostProcessing",new ListTag(9,post));
        fields.putAll(SavedChunkTicks.WORLDGEN.pack(0L,body.ticks()).children());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        fields.put("Heightmaps",new CompoundTag(heights));
        var result=source.withTag(new CompoundTag(fields));
        boolean accepted=gapProof!=null?(reached?structuredReachedDecorationSource(result,dim.minY(),dim.sections())
                :structuredDecoratedRetrogenSource(result,dim.minY(),dim.sections()))
                :reached?(lostTerrain?ordinaryDecoratedDependency(result,dim.minY(),dim.sections())
                :reachedLegacyDecoration(result,dim.minY(),dim.sections())):parkedRetrogen(result,dim.minY(),dim.sections());
        return accepted?Optional.of(result):Optional.empty();
    }

    static boolean savedPrefix(ChunkNbtDocument doc,int minY,int sections){
        return terrain(doc,minY,sections)||parkedRetrogen(doc,minY,sections)
                ||reachedLegacyTerrain(doc,minY,sections)||reachedLegacyDecoration(doc,minY,sections)
                ||ordinaryDecoratedDependency(doc,minY,sections);
    }

    static boolean terrain(ChunkNbtDocument doc,int minY,int sections){
        var f=doc.tag().children();
        if(!"terrain".equals(path(f.get("status")))||!(f.get("DataVersion") instanceof IntTag v)
                ||v.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1||!emptyStructures(f.get("structures")))return false;
        for(String key:List.of("retrogen","below_zero_retrogen","UpgradeData","blending_data","carving_mask"))
            if(f.containsKey(key))return false;
        for(String key:List.of("block_entities","entities"))if(!emptyList(f.get(key)))return false;
        if(!tickRows(doc))return false;
        if(f.containsKey("isLightOn")&&!(f.get("isLightOn") instanceof ByteTag b&&b.value()==0))return false;
        if(!SavedPostProcessing.supported(doc,minY,sections))return false;
        return doc.sections().stream().noneMatch(sec->sec.tag().children().containsKey("BlockLight")||sec.tag().children().containsKey("SkyLight"));
    }

    private static final Set<String> TICK_FIELDS=Set.of("i","x","y","z","p","t");
    private static boolean tickRows(ChunkNbtDocument doc){
        var fields=doc.tag().children();
        int count=0;
        for(String k:List.of("block_ticks","fluid_ticks")){
            if(emptyList(fields.get(k)))continue;
            if(!(fields.get(k) instanceof ListTag list)||list.elementType()!=10)return false;
            count+=list.elements().size();
            for(var entry:list.elements()){
                if(!(entry instanceof CompoundTag row)||!TICK_FIELDS.equals(row.children().keySet()))return false;
                for(String n:List.of("x","y","z","p","t"))if(!(row.children().get(n) instanceof IntTag))return false;
            }
        }
        if(count==0)return true;
        try{
            var queues=SavedChunkTicks.WORLDGEN.read(doc.position(),doc.tag());
            return queues.blocks().size()+queues.fluids().size()==count;
        }catch(IllegalArgumentException invalid){return false;}
    }

    /** Native parked old body with no blending area, already decorated.
     * This is only a physical shape for adjacent late writes, never an
     * admission of its own feature or initial-mob step. */
    static boolean markedLateWritable(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return doc.tag().children().get("retrogen") instanceof CompoundTag retro
                &&markedLateShape(doc,dim,hasMarkedLateLight(doc),retro,false);
    }
    static boolean hasMarkedLateLight(ChunkNbtDocument doc){
        return doc.sections().stream().anyMatch(section->section.tag().children().containsKey("SkyLight")
                ||section.tag().children().containsKey("BlockLight"));
    }
    /** The server's newer body has the same strict opaque-light shape.
     * Neither the old nor latest saved layers are read by a feature pass. */
    static boolean markedLateNewest(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return markedLateWritable(doc,dim);
    }
    /** The marked FEATURES source can only lose its marker on the exact
     * server-owned latest INITIALIZE_LIGHT save whose target is that stage.
     * This is a late-write receipt, not its own initial-mob admission. */
    static boolean markedLateReachedNewest(ChunkNbtDocument before,ChunkNbtDocument newest,SavedChunkFeed.Dimension dim){
        return before.tag().children().get("retrogen") instanceof CompoundTag retro
                &&retrogenTarget(retro).equals("initialize_light")
                &&path(before.tag().children().get("status")).equals("features")
                &&markedLateWritable(before,dim)&&!newest.tag().children().containsKey("retrogen")
                &&markedLateShape(newest,dim,hasMarkedLateLight(newest),retro,true);
    }
    private static boolean markedLateShape(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean retainedLight,
                                           CompoundTag retro,boolean reached){
        if(dim.minY()!=-64||dim.sections()!=24)return false;
        var f=doc.tag().children();String stage=path(f.get("status"));String targetName=retrogenTarget(retro);
        if(!pastFeaturesRetrogen(retro)
                ||(reached?!targetName.equals("initialize_light")||!stage.equals(targetName)
                    :RETRO_STAGE.indexOf(stage)>=RETRO_STAGE.indexOf(targetName))
                ||!new ByteTag((byte)1).equals(retro.children().get("has_below_zero_retrogen"))
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(retro.children().keySet())
                ||!Set.of("features","initialize_light").contains(path(f.get("status")))
                ||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(-4).equals(f.get("yPos"))||!new ByteTag((byte)0).equals(f.get("isLightOn"))
                ||!structuredFields(f.get("structures"))||!emptyStructures(f.get("structures"))
                ||!emptyList(f.get("entities"))||!emptyList(f.get("block_entities"))
                ||!(f.get("LastUpdate") instanceof LongTag)||!(f.get("InhabitedTime") instanceof LongTag)
                ||!tickRows(doc)||doc.sections().size()<24||doc.sections().size()>(retainedLight?26:24)
                ||!(f.get("Heightmaps") instanceof CompoundTag maps)||maps.children().size()!=WorldChunk.Heightmap.values().length)
            return false;
        for(String key:List.of("blending_data","UpgradeData","below_zero_retrogen","carving_mask"))if(f.containsKey(key))return false;
        var raw=retro.children();
        if(raw.containsKey("missing_bedrock")&&(!(raw.get("missing_bedrock") instanceof LongArrayTag words)||words.value().length>4))return false;
        if(!(raw.get("statuses_to_rerun") instanceof ListTag stages)||stages.elementType()!=8)return false;
        int target=RETRO_STAGE.indexOf(retrogenTarget(retro));
        for(var rerun:stages.elements())if(RETRO_STAGE.indexOf(path(rerun))>target)return false;
        var reg=VanillaWorldRegistries.v26_4_1();
        var shape=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        try{
            // The adjacent feature owner retains valid pending offsets; it
            // does NOT run the old column's own post-processing. Its separate
            // FULL admission still needs SavedPostProcessing.supported.
            SavedPostProcessing.offsets(doc,-64,24);
            for(var kind:WorldChunk.Heightmap.values()){
                if(!(maps.children().get(kind.name()) instanceof LongArrayTag words))return false;
                shape.setHeightWords(kind,words.value());
            }
            var seen=new HashSet<Integer>();int previous=-6;
            for(var section:doc.sections()){
                int y=section.y();
                if(y< -5||y>20||!seen.add(y))return false;
                var fields=section.tag().children();
                boolean sky=fields.containsKey("SkyLight"),block=fields.containsKey("BlockLight");
                if(!retainedLight&&(sky||block||y< -4||y>=20))return false;
                if(retainedLight){
                    // Native ChunkData.add_light inserts lower/upper boundary
                    // sections outside the 24 terrain rows in height order.
                    if(y<=previous||!List.copyOf(fields.keySet()).equals(List.copyOf(section.nativeOrder().tag().children().keySet())))
                        return false;
                    previous=y;
                    if(sky)section.light(true);
                    if(block)section.light(false);
                    if(y< -4||y>=20){
                        if(!(sky||block)||!Set.of("Y","SkyLight","BlockLight").containsAll(fields.keySet()))return false;
                        continue;
                    }
                }
                if(section.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                        ||section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty()
                        ||section.palette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes()).isEmpty())return false;
            }
            for(int y=-4;y<20;y++)if(!seen.contains(y))return false;
        }catch(IllegalArgumentException|NoSuchElementException invalid){return false;}
        return true;
    }

    /** An already decorated unlit stock neighbor can receive later decoration, but not replay its own pass. */
    static boolean lateWritable(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim) {
        var fields=doc.tag().children();
        String stage=path(fields.get("status"));
        if(!("features".equals(stage)||"initialize_light".equals(stage))
                ||!emptyList(fields.get("block_entities"))||!emptyStructures(fields.get("structures")))return false;
        if(fields.containsKey("retrogen")){
            if(!markedLateWritable(doc,dim))return false;
        }else{
            if(!readyToPromote(doc,true,false,dim)||doc.sections().size()!=dim.sections())return false;
            var registry=VanillaWorldRegistries.v26_4_1();
            for(int y=dim.minY()>>4;y<dim.maxY()>>4;y++){
                var section=doc.section(y);
                if(section.isEmpty()||section.orElseThrow().palette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes()).isEmpty())return false;
                section.orElseThrow().validatePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates());
                section.orElseThrow().validatePalette(RuntimePalette.Kind.BIOMES,registry.biomes());
            }
        }
        // Proto chunks scheduled work without delays. Do not normalize an unknown saved delay here.
        for(String key:List.of("block_ticks","fluid_ticks"))if(fields.get(key) instanceof ListTag rows)
            for(var row:rows.elements())if(row instanceof CompoundTag c&&!new IntTag(0).equals(c.children().get("t")))return false;
        return true;
    }

    static boolean readyToPromote(ChunkNbtDocument doc,boolean emptySpawnStep,boolean namedEntities,SavedChunkFeed.Dimension dim) {
        var fields=doc.tag().children();
        if(!(fields.get("DataVersion") instanceof IntTag v)||v.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||fields.containsKey("retrogen")||!namedEntities&&!emptyList(fields.get("entities")))return false;
        String stage=path(fields.get("status"));
        boolean marker=!emptyList(fields.get("block_entities"))&&SavedPendingBlockEntity.supportsProto(doc,dim);
        if(stage.equals("features")&&(!emptyStructures(fields.get("structures"))||!emptyList(fields.get("block_entities"))&&!marker))return false;
        if(!stage.equals("spawn")){
            // A saved light stage still needs its generator's original-mob step unless it is known to do nothing.
            if(!emptySpawnStep||fields.containsKey("UpgradeData")||fields.containsKey("below_zero_retrogen")
                    ||fields.containsKey("carving_mask")||fields.containsKey("blending_data"))return false;
            Tag flag=fields.get("isLightOn");
            if(stage.equals("initialize_light")||stage.equals("features")){
                if(!tickRows(doc))return false;
                if(flag!=null&&(!(flag instanceof ByteTag b)||b.value()!=0))return false;
                // Don't seed a fresh light step with untrusted layers from an unfinished save.
                for(var section:doc.sections())if(section.tag().children().containsKey("BlockLight")
                        ||section.tag().children().containsKey("SkyLight"))return false;
            }else if(!stage.equals("light")||!(flag instanceof ByteTag b)||b.value()==0)return false;
        }
        if(SavedPostProcessing.hasMarks(doc)&&!emptyList(fields.get("block_entities"))&&!marker)return false;
        return SavedPostProcessing.supported(doc,dim.minY(),dim.sections());
    }

    /** CAL-3243: a valid lit-only retrogen is upgrading, so native lit_as_saved
     * skips its initial-mob step. This does not admit an unlit or custom chunk. */
    static boolean litRetrogen(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return litRetrogen(doc,dim,false);
    }

    /** Shape only; a positive structure body still needs the actual stock
     * immutable start/ref proof supplied by its owning generator. */
    static boolean structuredLitRetrogenSource(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return litRetrogen(doc,dim,true);
    }

    private static boolean litRetrogen(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean structured){
        if(dim.minY()!=-64||dim.sections()!=24||!dim.hasSky())return false;
        var f=doc.tag().children();
        String stage=path(f.get("status"));
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(dim.minSection()).equals(f.get("yPos"))
                ||!new ByteTag((byte)1).equals(f.get("isLightOn"))
                ||!(f.get("retrogen") instanceof CompoundTag r)||!pastSpawnRetrogen(r)
                ||(structured?emptyStructures(f.get("structures"))||!structuredFields(f.get("structures"))
                    :!emptyStructures(f.get("structures"))))return false;
        var raw=r.children();
        if(!stage.equals("light")&&!(stage.equals("spawn")&&path(raw.get("target_status")).equals("full")))return false;
        if(!new ByteTag((byte)1).equals(raw.get("has_below_zero_retrogen"))
                ||!(raw.get("statuses_to_rerun") instanceof ListTag stages)||stages.elementType()!=8
                ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(raw.keySet()))
            return false;
        for(var entry:stages.elements())if(!STAGES.contains(path(entry)))return false;
        if(raw.containsKey("missing_bedrock")&&(!(raw.get("missing_bedrock") instanceof LongArrayTag words)
                ||words.value().length>4))return false;
        return litBody(doc,dim,false,structured&&stage.equals("light"));
    }

    /** Native LIGHT target has now removed its upgrade marker. The old saved
     * terrain/light is already whole; the caller must prove the ordinary
     * original-mob step is empty, not treat this as an upgrading marked chunk. */
    static boolean reachedLegacyLight(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return reachedLegacyLight(doc,dim,false);
    }

    static boolean structuredReachedLightSource(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return reachedLegacyLight(doc,dim,true);
    }

    private static boolean reachedLegacyLight(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean structured){
        if(dim.minY()!=-64||dim.sections()!=24||!dim.hasSky())return false;
        var f=doc.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(dim.minSection()).equals(f.get("yPos"))
                ||!new ByteTag((byte)1).equals(f.get("isLightOn"))
                ||f.containsKey("retrogen")||!path(f.get("status")).equals("light")
                ||(structured?emptyStructures(f.get("structures"))||!structuredFields(f.get("structures"))
                    :!emptyStructures(f.get("structures")))||!canonicalReachedMetadata(doc))return false;
        return litBody(doc,dim,true,structured);
    }

    /** Native saved_of returns Saved.Full for every effective LIGHT-or-later
     * status, independently of the parked chunk's own remaining spawn step.
     * Only a complete canonical stock physical terminal body is a read-only
     * lighting dependency. This does not authorize promoting that body. */
    static boolean terminalLightingDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return terminalLightingDependency(doc,dim,false);
    }

    /** Shape receipt for the existing independently verified positive
     * structure start/ref owner. It grants no start geometry or admission. */
    static boolean structuredTerminalLightingDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return terminalLightingDependency(doc,dim,true);
    }

    private static boolean terminalLightingDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean structured){
        var f=doc.tag().children();
        if(dim.minY()!=-64||dim.sections()!=24||!dim.hasSky()
                ||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))
                ||!new IntTag(dim.minSection()).equals(f.get("yPos"))
                ||!new ByteTag((byte)1).equals(f.get("isLightOn"))
                ||!Set.of("light","spawn","full").contains(path(f.get("status")))
                ||(structured?!structuredFields(f.get("structures")):!emptyStructures(f.get("structures"))))return false;
        if(f.containsKey("blending_data")||f.containsKey("UpgradeData")){
            if(!canonicalReachedMetadata(doc))return false;
        }
        if(f.containsKey("retrogen")){
            if(!litRetrogen(doc,dim,structured&&!emptyStructures(f.get("structures")))
                    ||!(f.get("retrogen") instanceof CompoundTag r)
                    ||RETRO_STAGE.indexOf(retrogenTarget(r))<=RETRO_STAGE.indexOf(path(f.get("status"))))return false;
        }
        return litBody(doc,dim,true);
    }

    /** Saved.Decorated is also terminal for feature work. The neighbour
     * may still need its own light or original-mob stage; this is a read-only
     * dependency and not a promotion. Retain only complete canonical bodies. */
    static boolean decoratedLightingDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        if(!dim.hasSky())return false;
        var fields=doc.tag().children();
        if(fields.containsKey("retrogen")){
            if(!(fields.get("retrogen") instanceof CompoundTag r)
                    ||!new ByteTag((byte)1).equals(r.children().get("has_below_zero_retrogen"))
                    ||!Set.of("target_status","statuses_to_rerun","has_below_zero_retrogen","missing_bedrock").containsAll(r.children().keySet())
                    ||!parkedRetrogen(doc,dim.minY(),dim.sections()))return false;
            var projected=new LinkedHashMap<>(fields);projected.remove("retrogen");
            doc=doc.withTag(new CompoundTag(projected));
        }
        return reachedLegacyDecoration(doc,dim.minY(),dim.sections())
                ||ordinaryDecoratedDependency(doc,dim.minY(),dim.sections());
    }

    private static final Set<String> RETAINED_IMPOSTER_CONTAINERS=Set.of("minecraft:chest","minecraft:barrel",
            "minecraft:dispenser","minecraft:dropper");

    /**
     * Native RegionChunk.imposter_of keeps the ordinary FULL save's pending and
     * already written block entities, but only its terrain is read by an
     * already-decorated center's private light step. Validate the real stock
     * row against its saved block and the existing canonical retained codec.
     * The temporary packed view checks the already known codec only; neither
     * that view nor the row-less light projection may be saved or activated.
     *
     * This is deliberately not part of terminalLightingDependency or
     * ordinaryStructuredFullDependency: active feature/terrain owners still
     * have no imposter write or BE materialization handoff.
     */
    static Optional<ChunkNbtDocument> retainedFullImposterLightProjection(ChunkNbtDocument doc,
                    SavedChunkFeed.Dimension dim){
        if(!SavedTerrainColumns.full(doc)||doc.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1)return Optional.empty();
        var fields=doc.tag().children();
        if(List.of("retrogen","blending_data","UpgradeData","calcite:provider_biomes")
                .stream().anyMatch(fields::containsKey)
                ||!(fields.get("block_entities") instanceof ListTag rows)||rows.elementType()!=10
                ||rows.elements().isEmpty()||rows.elements().size()>1024)return Optional.empty();
        var validation=new ArrayList<Tag>(rows.elements().size());
        for(var raw:rows.elements()){
            if(!(raw instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag id)
                    ||!RETAINED_IMPOSTER_CONTAINERS.contains(id.value())
                    ||!(row.children().get("keepPacked") instanceof ByteTag packed)
                    ||(packed.value()!=0&&packed.value()!=1))return Optional.empty();
            var copy=new LinkedHashMap<>(row.children());
            copy.put("keepPacked",new ByteTag((byte)1));
            validation.add(new CompoundTag(copy));
        }
        var checked=new LinkedHashMap<>(fields);
        checked.put("block_entities",new ListTag(10,validation));
        if(SavedPendingBlockEntity.retainedPackedRows(doc.withTag(new CompoundTag(checked)),dim,false).isEmpty())
            return Optional.empty();
        var projected=new LinkedHashMap<>(fields);
        projected.remove("block_entities");
        var light=doc.withTag(new CompoundTag(projected));
        return terminalLightingDependency(light,dim)?Optional.of(light):Optional.empty();
    }

    static boolean retainedLightingDependency(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return terminalLightingDependency(doc,dim)||decoratedLightingDependency(doc,dim)
                ||retainedFullImposterLightProjection(doc,dim).isPresent();
    }

    /** The saved old column's feature step is over. The past-spawn marker
     * already closes its original-mob step; earlier or reached targets must
     * separately prove the stock empty step from the actual dimension seed. */
    static boolean retainedLegacyLightingCenter(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean emptySpawnProof){
        if(!dim.hasSky())return false;
        var f=doc.tag().children();
        if(!f.containsKey("retrogen"))return emptySpawnProof&&reachedLegacyDecoration(doc,dim.minY(),dim.sections());
        if(!(f.get("retrogen") instanceof CompoundTag r)
                ||!pastSpawnRetrogen(r)&&!emptySpawnProof
                ||!decoratedLightingDependency(doc,dim))return false;
        var projected=new LinkedHashMap<>(f);projected.remove("retrogen");
        return reachedLegacyDecoration(doc.withTag(new CompoundTag(projected)),dim.minY(),dim.sections());
    }

    static boolean markedTerminalLightingCenter(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return retainedLegacyLightingCenter(doc,dim,false);
    }

    private static boolean litBody(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean strictReached){
        return litBody(doc,dim,strictReached,false);
    }

    private static boolean litBody(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean strictReached,boolean allowPacked){
        var f=doc.tag().children();
        for(String key:List.of("below_zero_retrogen","carving_mask"))if(f.containsKey(key))return false;
        if(!emptyList(f.get("entities"))||!retainedBlockEntities(doc,dim.minY(),dim.sections(),allowPacked))return false;
        if(!tickRows(doc)||!SavedPostProcessing.supported(doc,dim.minY(),dim.sections()))return false;
        return litSections(doc,dim,strictReached);
    }

    private static boolean litSections(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean strictReached){
        var f=doc.tag().children();
        if(!(f.get("Heightmaps") instanceof CompoundTag maps))return false;
        var reg=VanillaWorldRegistries.v26_4_1();
        var heights=new WorldChunk(dim.minY(),dim.sections(),ChunkProperties.vanilla26_4_1());
        try{
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                    WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)){
                if(!(maps.children().get(kind.name()) instanceof LongArrayTag words))return false;
                heights.setHeightWords(kind,words.value());
            }
            if(strictReached){
                for(var entry:maps.children().entrySet()){
                    WorldChunk.Heightmap kind=WorldChunk.Heightmap.valueOf(entry.getKey());
                    if(!(entry.getValue() instanceof LongArrayTag words))return false;
                    heights.setHeightWords(kind,words.value());
                }
            }
            var seen=new HashSet<Integer>();
            for(var sec:doc.sections()){
                int y=sec.y();
                if(y<dim.minSection()-1||y>dim.minSection()+dim.sections()||!seen.add(y))return false;
                sec.light(true);sec.light(false);
                if(y>=dim.minSection()&&y<dim.minSection()+dim.sections()){
                    if(sec.tag().children().containsKey("noise_biomes"))return false;
                    if(sec.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                            ||sec.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty())return false;
                }else if(strictReached&&List.of("block_states","biomes","noise_biomes").stream().anyMatch(sec.tag().children()::containsKey))
                    return false;
            }
            for(int y=dim.minSection();y<dim.minSection()+dim.sections();y++)if(!seen.contains(y))return false;
        }catch(IllegalArgumentException invalid){return false;}
        return true;
    }

    /** Exact canonical saved structure envelope, not a decoded-start admission. */
    static boolean structuredFields(Tag tag){
        if(!(tag instanceof CompoundTag c)||!c.children().keySet().equals(Set.of("starts","References"))
                ||!(c.children().get("starts") instanceof CompoundTag starts)
                ||!(c.children().get("References") instanceof CompoundTag refs))return false;
        for(var value:starts.children().values())if(!(value instanceof CompoundTag))return false;
        for(var value:refs.children().values())if(!(value instanceof LongArrayTag words)||words.value().length==0)return false;
        return true;
    }

    /** Complete only the light stage from the verified old terrain. Keep
     * original physical block/biome palettes, ticks, post marks, structures,
     * final heightmaps and unknown retained fields; only light, status and
     * native generation-only metadata may change. */
    static ChunkNbtDocument completeStructuredDecoration(ChunkNbtDocument source,FreshStockLighting.Generated generated,
                        SavedChunkFeed.Dimension dim,FreshWorldTerrain.StructureProof proof)throws IOException{
        var lit=generated.document();
        if(proof==null||!(structuredDecoratedRetrogenSource(source,dim.minY(),dim.sections())
                    &&(!parkedNeedsSpawnProof(source)||initialStockSpawnEmpty(proof.seed(),source.position()))
                ||structuredReachedDecorationSource(source,dim.minY(),dim.sections())&&initialStockSpawnEmpty(proof.seed(),source.position()))
                ||!proof.terminalPositive()||!source.position().equals(proof.position())||!source.position().equals(lit.position())
                ||!proof.structures().equals(source.tag().children().get("structures"))
                ||!proof.structures().equals(lit.tag().children().get("structures"))
                ||!generated.entities().isEmpty()||!generated.pois().isEmpty())
            throw new IOException("structured decorated retrogen lost its immutable source");
        var fields=new LinkedHashMap<>(litToFull(source).tag().children());
        if(!emptyList(fields.get("block_entities")))fields.put("block_entities",
                SavedPendingBlockEntity.retainedPackedRows(source,dim,true)
                        .orElseThrow(()->new IOException("structured decorated retrogen lost its packed stock rows")));
        var sections=new ArrayList<Tag>();
        var reg=VanillaWorldRegistries.v26_4_1();
        for(int y=dim.minSection()-1;y<=dim.minSection()+dim.sections();y++){
            var previous=source.section(y);var next=lit.section(y);
            if(previous.isEmpty()){
                if(next.isPresent())sections.add(next.orElseThrow().tag());
                continue;
            }
            var old=previous.orElseThrow();var fresh=next.orElseThrow();
            for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
                var names=kind==RuntimePalette.Kind.BLOCK_STATES?reg.blockStates():reg.biomes();
                var a=old.palette(kind,names).orElseThrow();var b=fresh.palette(kind,names).orElseThrow();
                for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    if(a.get(x,dy,z)!=b.get(x,dy,z))throw new IOException("structured decorated retrogen changed saved palette");
            }
            var tags=new LinkedHashMap<>(old.tag().children());
            tags.remove("noise_biomes");
            sections.add(new ChunkSectionNbt(new CompoundTag(tags)).withLight(true,fresh.light(true).orElse(null))
                    .withLight(false,fresh.light(false).orElse(null)).tag());
        }
        fields.put("sections",new ListTag(10,sections));fields.put("isLightOn",new ByteTag((byte)1));
        return source.withTag(new CompoundTag(fields));
    }

    static Optional<ChunkNbtDocument> promoteStructuredLitRetrogen(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,
                                                                  FreshWorldTerrain.StructureProof proof){
        return proof!=null&&(structuredLitRetrogenSource(doc,dim)
                ||structuredReachedLightSource(doc,dim)&&initialStockSpawnEmpty(proof.seed(),doc.position()))
                &&proof.position().equals(doc.position())
                &&proof.terminalPositive()&&proof.structures().equals(doc.tag().children().get("structures"))
                ?Optional.of(litToFull(doc)):Optional.empty();
    }

    static Optional<ChunkNbtDocument> promoteLitRetrogen(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        return litRetrogen(doc,dim)?Optional.of(litToFull(doc)):Optional.empty();
    }

    static Optional<ChunkNbtDocument> promoteReachedLegacyLight(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean emptySpawnProof){
        return emptySpawnProof&&reachedLegacyLight(doc,dim)?Optional.of(litToFull(doc)):Optional.empty();
    }

    private static ChunkNbtDocument litToFull(ChunkNbtDocument doc){
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:full"));
        fields.remove("retrogen");fields.remove("entities");
        // LevelChunk's heightmapsAfter does not keep the two generation-only maps.
        var maps=new LinkedHashMap<>(((CompoundTag)fields.get("Heightmaps")).children());
        maps.remove("WORLD_SURFACE_WG");maps.remove("OCEAN_FLOOR_WG");
        fields.put("Heightmaps",new CompoundTag(maps));
        return doc.withTag(new CompoundTag(fields));
    }

    /** Unlit input is still provisional. Its holder must complete and save the real light update. */
    static Optional<ChunkNbtDocument> promote(ChunkNbtDocument doc,boolean emptySpawnStep,boolean namedEntities,SavedChunkFeed.Dimension dim) {
        if(!readyToPromote(doc,emptySpawnStep,namedEntities,dim))return Optional.empty();
        var fields=doc.tag().children();
        var updated=new LinkedHashMap<>(fields);
        updated.put("status",new StringTag("minecraft:full"));
        updated.remove("entities");
        if(SavedPendingBlockEntity.supportsProto(doc,dim))SavedPendingBlockEntity.writePacked(updated,doc);
        String stage=path(fields.get("status"));
        if((stage.equals("features")||stage.equals("initialize_light"))
                &&(!emptyList(fields.get("block_ticks"))||!emptyList(fields.get("fluid_ticks")))){
            // Native resumes unlit saves through RegionChunk, which does not keep the old delays.
            // A lit LIGHT or SPAWN save loads its queues directly instead.
            var codec=SavedChunkTicks.WORLDGEN;
            var before=codec.read(doc.position(),doc.tag());
            var tags=codec.pack(0,new SavedChunkTicks.Queues(zeroDelay(before.blocks()),zeroDelay(before.fluids()))).children();
            for(String k:List.of("block_ticks","fluid_ticks"))updated.put(k,tags.get(k));
        }
        return Optional.of(doc.withTag(new CompoundTag(updated)));
    }

    private static List<calcite.game.ScheduledBlockTicks.Saved> zeroDelay(List<calcite.game.ScheduledBlockTicks.Saved> ticks){
        return ticks.stream().map(t->new calcite.game.ScheduledBlockTicks.Saved(t.kind(),t.position(),0,t.priority())).toList();
    }

    /** Preserve source fields and section extensions while replacing generated terrain and light. */
    static ChunkNbtDocument merge(ChunkNbtDocument source,FreshStockLighting.Generated result,
                                  SavedChunkFeed.Dimension dimension)throws IOException {
        return merge(source,result,dimension,false);
    }
    static ChunkNbtDocument merge(ChunkNbtDocument source,FreshStockLighting.Generated result,
                                  SavedChunkFeed.Dimension dimension,boolean provedPreTerrainRetrogen)throws IOException {
        return merge(source,result,dimension,provedPreTerrainRetrogen,null);
    }

    static ChunkNbtDocument mergeStructuredGap(ChunkNbtDocument source,FreshStockLighting.Generated result,
                         SavedChunkFeed.Dimension dimension,FreshWorldTerrain.StructureProof proof)throws IOException{
        if(!structuredGapSource(source,dimension.minY(),dimension.sections())||proof==null||!proof.activeGap()
                ||parkedNeedsSpawnProof(source)&&!initialStockSpawnEmpty(proof.seed(),source.position())
                ||!proof.position().equals(source.position())||!proof.structures().equals(source.tag().children().get("structures"))
                ||!emptyList(result.document().tag().children().get("block_entities"))||!result.pois().isEmpty())
            throw new IOException("retrogen village gap lost its immutable source");
        return merge(source,result,dimension,false,proof);
    }

    private static ChunkNbtDocument merge(ChunkNbtDocument source,FreshStockLighting.Generated result,
                                  SavedChunkFeed.Dimension dimension,boolean provedPreTerrainRetrogen,
                                  FreshWorldTerrain.StructureProof gapProof)throws IOException {
        boolean carriedTerrain=savedPrefix(source,dimension.minY(),dimension.sections())
                ||gapProof!=null&&structuredGapTerrainSource(source,dimension.minY(),dimension.sections());
        boolean lostTerrain=provedPreTerrainRetrogen&&lostTerrainRetrogenInput(source,dimension.minY(),dimension.sections());
        if(!supported(source)&&!carriedTerrain&&gapProof==null
                &&!(provedPreTerrainRetrogen&&dimension.hasSky()&&guardedPreTerrainInput(source,dimension.minY(),dimension.sections())))
            throw new IOException("unsupported saved protochunk");
        var generated=result.document();
        if(!source.position().equals(generated.position())||!result.entities().isEmpty()
                ||!emptyStructures(generated.tag().children().get("structures")))
            throw new IOException("legacy protochunk requires a structure or entity handoff");
        try {
            var level=new NoiseTerrain.Level(dimension.minY(),dimension.sections()*16);
            int[] before=SavedTerrainColumns.blocks(source,level),after=SavedTerrainColumns.blocks(generated,level);
            var registry=VanillaWorldRegistries.v26_4_1().biomes();
            for(var section:source.sections()) {
                if(section.y()<(dimension.minY()>>4)||section.y()>=(dimension.maxY()>>4))continue;
                section.validatePalette(RuntimePalette.Kind.BIOMES,registry);
                section.validatePalette(RuntimePalette.Kind.NOISE_BIOMES,registry);
            }
            var oldEntities=compounds(source.tag().children().get("block_entities"));
            var newEntities=compounds(generated.tag().children().get("block_entities"));
            var positions=new HashSet<calcite.game.BlockPos>();
            for(var entity:oldEntities) {
                var p=entityPosition(entity,source.position(),dimension);
                if(!positions.add(p))throw new IOException("duplicate saved block entity");
                int index=((p.y()-level.minY())<<8)|((p.z()&15)<<4)|(p.x()&15);
                if(before[index]!=after[index])throw new IOException("retrogen changed a saved block entity's block");
            }
            for(var entity:newEntities)if(!positions.add(entityPosition(entity,source.position(),dimension)))
                throw new IOException("retrogen would replace a saved block entity");
            oldEntities.addAll(newEntities);
            var fields=new LinkedHashMap<>(source.tag().children());
            var fresh=generated.tag().children();
            var oldSections=new LinkedHashMap<Integer,ChunkSectionNbt>();
            for(var section:source.sections())if(oldSections.put(section.y(),section)!=null)
                throw new IOException("duplicate saved section");
            var newSections=new LinkedHashMap<Integer,ChunkSectionNbt>();
            for(var section:generated.sections())if(newSections.put(section.y(),section)!=null)
                throw new IOException("duplicate generated section");
            var ys=new TreeSet<Integer>();ys.addAll(oldSections.keySet());ys.addAll(newSections.keySet());
            var sections=new ArrayList<Tag>();
            for(int y:ys) {
                var old=oldSections.get(y);var next=newSections.get(y);
                var section=new LinkedHashMap<String,Tag>(old==null?Map.of():old.tag().children());
                // The 5013 shape can omit whole sections. Within its regenerated
                // terrain range, use the same section identity/order as one
                // whose old record kept only its obsolete biome container.
                if(lostTerrain&&old==null&&next!=null&&y>=dimension.minSection()&&y<dimension.minSection()+dimension.sections())
                    section.put("Y",next.tag().children().get("Y"));
                for(String key:List.of("block_states","biomes","noise_biomes","SkyLight","BlockLight")) {
                    section.remove(key);
                    if(next!=null&&next.tag().children().containsKey(key))section.put(key,next.tag().children().get(key));
                }
                if(old==null&&next!=null)section.putAll(next.tag().children());
                var merged=new CompoundTag(section);
                // The proved village-gap route can also be parked as a Decorated RegionChunk.
                // Both native save routes repack the same section tags in stock writer order.
                sections.add(gapProof==null?merged:new ChunkSectionNbt(merged).nativeOrder().tag());
            }
            fields.put("sections",new ListTag(10,sections));
            fields.put("block_entities",new ListTag(oldEntities.isEmpty()?0:10,new ArrayList<Tag>(oldEntities)));
            for(String key:List.of("block_ticks","fluid_ticks"))
                fields.put(key,carriedTerrain?fresh.get(key):mergeTicks(fields.get(key),fresh.get(key)));
            if(carriedTerrain&&SavedPostProcessing.hasMarks(source)
                    &&!SavedPostProcessing.supported(generated,dimension.minY(),dimension.sections()))
                throw new IOException("decoration left an unsupported post-processing mark");
            fields.put("PostProcessing",carriedTerrain?fresh.get("PostProcessing"):mergePost(fields.get("PostProcessing"),fresh.get("PostProcessing")));
            for(String key:List.of("Heightmaps","isLightOn","status")) {
                if(!fresh.containsKey(key))throw new IOException("missing generated field "+key);
                fields.put(key,fresh.get(key));
            }
            fields.remove("retrogen");fields.remove("entities");
            return source.withTag(new CompoundTag(fields));
        }catch(IllegalArgumentException|ClassCastException invalid) {
            throw new IOException("invalid legacy protochunk data",invalid);
        }
    }

    private static ArrayList<CompoundTag> compounds(Tag tag)throws IOException {
        var out=new ArrayList<CompoundTag>();
        if(tag==null)return out;
        if(!(tag instanceof ListTag list)||(!list.elements().isEmpty()&&list.elementType()!=10))
            throw new IOException("expected compound list");
        for(var entry:list.elements()) {
            if(!(entry instanceof CompoundTag c))throw new IOException("expected compound");
            out.add(c);
        }
        return out;
    }
    private static calcite.game.BlockPos entityPosition(CompoundTag entity,ChunkPos chunk,SavedChunkFeed.Dimension dim)
            throws IOException {
        var f=entity.children();
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)
                ||(x.value()>>4)!=chunk.x()||(z.value()>>4)!=chunk.z()
                ||y.value()<dim.minY()||y.value()>=dim.maxY())
            throw new IOException("invalid block entity position");
        return new calcite.game.BlockPos(x.value(),y.value(),z.value());
    }
    private record TickKey(String kind,int x,int y,int z) {}
    private static TickKey tickKey(CompoundTag tag)throws IOException {
        var f=tag.children();
        if(!(f.get("i") instanceof StringTag i)||!(f.get("x") instanceof IntTag x)
                ||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))
            throw new IOException("invalid saved tick");
        return new TickKey(i.value(),x.value(),y.value(),z.value());
    }
    private static ListTag mergeTicks(Tag before,Tag after)throws IOException {
        var out=compounds(before);var keys=new HashSet<TickKey>();
        for(var tick:out)keys.add(tickKey(tick));
        for(var tick:compounds(after))if(keys.add(tickKey(tick)))out.add(tick);
        return new ListTag(out.isEmpty()?0:10,new ArrayList<Tag>(out));
    }
    private static ListTag mergePost(Tag before,Tag after)throws IOException {
        if(before!=null&&!(before instanceof ListTag)||after!=null&&!(after instanceof ListTag))
            throw new IOException("invalid post-processing lists");
        var a=before instanceof ListTag l?l.elements():List.<Tag>of();
        var b=after instanceof ListTag l?l.elements():List.<Tag>of();
        var out=new ArrayList<Tag>();
        for(int i=0;i<Math.max(a.size(),b.size());i++) {
            var values=new ArrayList<Tag>();var seen=new HashSet<Short>();
            int partIndex=0;
            for(Tag part:List.of(i<a.size()?a.get(i):new ListTag(0,List.of()),
                    i<b.size()?b.get(i):new ListTag(0,List.of()))) {
                if(!(part instanceof ListTag list))throw new IOException("invalid post-processing section");
                for(var entry:list.elements()) {
                    if(!(entry instanceof ShortTag s))throw new IOException("invalid post-processing offset");
                    if(seen.add(s.value())||partIndex==0)values.add(s);
                }
                partIndex++;
            }
            out.add(new ListTag(values.isEmpty()?0:2,values));
        }
        return new ListTag(out.isEmpty()?0:9,out);
    }
}
