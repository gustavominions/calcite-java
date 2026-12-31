package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** Keep the saved border's stage and metadata while returning its later block/tick/mark edits. */
final class LateProtoDecoration {
    private LateProtoDecoration(){}

    static Optional<StockWorldGeneration.LateDecoration> merge(ChunkNbtDocument before,FeatureRegion.Chunk made){
        // Entity and POI ownership needs its own handoff. Never publish a partial replacement.
        if(!made.blockEntities.isEmpty()||!made.entities.isEmpty()||!made.savedPois().isEmpty())
            throw new UnsupportedOperationException("late saved decoration requires an entity or POI handoff");
        var level=made.level;
        var original=SavedTerrainColumns.blocks(before,level);
        var queues=SavedChunkTicks.WORLDGEN.read(before.position(),before.tag());
        var changedQueues=new SavedChunkTicks.Queues(queued(made.blocksScheduled),queued(made.fluidsScheduled));
        var oldMarks=SavedPostProcessing.hasMarks(before)?SavedPostProcessing.offsets(before,level.minY(),level.height()/16)
                :java.util.Collections.nCopies(level.height()/16,List.<Integer>of());
        boolean blocksChanged=!Arrays.equals(original,made.blocks),ticksChanged=!queues.equals(changedQueues),
                marksChanged=!oldMarks.equals(made.post);
        // A marked old neighbor currently owns only the independently
        // checked mark-preserving block delta. Its deferred work is kept
        // exactly, never run or changed by this narrower handoff.
        if(before.tag().children().containsKey("retrogen")&&(ticksChanged||marksChanged))
            throw new UnsupportedOperationException("marked late retrogen changed pending work");
        if(!blocksChanged&&!ticksChanged&&!marksChanged)return Optional.empty();

        var updated=before;
        var blockRegistry=VanillaWorldRegistries.v26_4_1().blockStates();
        if(blocksChanged){
            for(int i=0;i<level.height()/16;i++){
                int start=i*4096,stop=start+4096;
                if(Arrays.equals(original,start,stop,made.blocks,start,stop))continue;
                int y=(level.minY()>>4)+i;
                var section=updated.section(y).orElseThrow();
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),made.rawBlock(start));
                for(int j=start+1;j<stop;j++)palette.set(j-start,made.rawBlock(j));
                updated=updated.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry,palette));
            }
        }
        var fields=new LinkedHashMap<>(updated.tag().children());
        if(blocksChanged){
            var heights=fields.get("Heightmaps") instanceof CompoundTag h?new LinkedHashMap<>(h.children()):new LinkedHashMap<String,Tag>();
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                    WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)){
                var words=new BitStorage(32-Integer.numberOfLeadingZeros(level.height()),256);
                for(int z=0;z<16;z++)for(int x=0;x<16;x++)words.set((z<<4)|x,made.height(kind,x,z)-level.minY());
                heights.put(kind.name(),new LongArrayTag(words.words()));
            }
            fields.put("Heightmaps",new CompoundTag(heights));
        }
        if(ticksChanged){
            var packed=SavedChunkTicks.WORLDGEN.pack(0,changedQueues).children();
            if(!queues.blocks().equals(changedQueues.blocks()))fields.put("block_ticks",packed.get("block_ticks"));
            if(!queues.fluids().equals(changedQueues.fluids()))fields.put("fluid_ticks",packed.get("fluid_ticks"));
        }
        if(marksChanged){
            var post=new ArrayList<Tag>();
            for(var section:made.post){
                var offsets=new ArrayList<Tag>();
                for(int offset:section)offsets.add(new ShortTag((short)offset));
                post.add(new ListTag(offsets.isEmpty()?0:2,offsets));
            }
            fields.put("PostProcessing",new ListTag(9,post));
        }
        return Optional.of(new StockWorldGeneration.LateDecoration(before,updated.withTag(new CompoundTag(fields))));
    }

    /**
     * CAL-2884: put the generator's changes over the newest compatible partial
     * save, not over the old snapshot it decorated. Java's detached cohorts do
     * not share mutable terrain with storage: if anything the cohort actually
     * consumed changed, discard the candidate and let the ticket retry.
     */
    static Optional<ChunkNbtDocument> overNewest(StockWorldGeneration.LateDecoration change,
            ChunkNbtDocument newest,SavedChunkFeed.Dimension dimension) {
        var before=change.before();var after=change.after();
        boolean marked=before.tag().children().containsKey("retrogen");
        boolean reached=marked&&LegacyProtoCompletion.markedLateReachedNewest(before,newest,dimension);
        boolean initialLight=marked&&LegacyProtoCompletion.hasMarkedLateLight(before);
        boolean hasLatestLight=LegacyProtoCompletion.hasMarkedLateLight(newest);
        // Ordinary generation has already supplied a valid no-light late
        // delta; only the latest server-owned opaque SavedLight is new.
        // Do not relax lateWritable or allow generation to consume it.
        boolean ordinaryLight=!marked&&hasLatestLight&&ordinaryLatestLight(before,after,newest,dimension);
        boolean latestLight=hasLatestLight&&(marked||ordinaryLight);
        boolean rebaseLight=initialLight||latestLight;
        if(!before.position().equals(newest.position())||!retainsMetadata(before,after)
                ||marked&&change.marked()==null
                ||!reached&&!(ordinaryLight||(rebaseLight?LegacyProtoCompletion.markedLateNewest(newest,dimension)
                    :LegacyProtoCompletion.lateWritable(newest,dimension))))return Optional.empty();
        // A later unloaded decorated save can be INITIALIZE_LIGHT, but never
        // move a snapshot backwards or overwrite a lit/full body.
        if(stage(before).equals("initialize_light")&&!stage(newest).equals("initialize_light"))return Optional.empty();
        var original=new LinkedHashMap<>(before.tag().children());
        var latest=new LinkedHashMap<>(newest.tag().children());
        for(String key:List.of("LastUpdate","InhabitedTime")){
            var tag=latest.get(key);
            if(tag!=null&&!(tag instanceof LongTag))return Optional.empty();
        }
        // The server owns status and times. Both admissible records are unlit,
        // with no deferred entity/POI/reference ownership changes. A byte-zero
        // light flag and an absent flag are equivalent at this stage.
        for(String key:List.of("status","LastUpdate","InhabitedTime","isLightOn")){
            original.remove(key);latest.remove(key);
        }
        if(reached)original.remove("retrogen"); // only the proved reached INIT save owns this removal
        if(rebaseLight){
            // Native SavedLight is retained separately from the actual
            // region's brightness data. All consumed interior source
            // fields must match after removing only the opaque light.
            original.remove("sections");latest.remove("sections");
            for(int y=dimension.minSection();y<dimension.minSection()+dimension.sections();y++){
                var old=before.section(y);var found=newest.section(y);
                if(old.isEmpty()||found.isEmpty())return Optional.empty();
                if(!withoutLight(old.orElseThrow()).equals(withoutLight(found.orElseThrow())))return Optional.empty();
            }
        }
        if(!original.equals(latest))return Optional.empty();
        var fields=new LinkedHashMap<>(newest.tag().children());
        if(rebaseLight){
            // Native late_data chooses the latest SavedLight as an entire
            // cut if any layer exists; otherwise it falls back to the
            // initially retained layer set. Never merge by section.
            var lightSource=latestLight?newest:before;
            var sections=new ArrayList<Tag>();
            lightSource.section(dimension.minSection()-1).ifPresent(s->sections.add(s.tag()));
            for(int y=dimension.minSection();y<dimension.minSection()+dimension.sections();y++){
                var latestSection=newest.section(y).orElseThrow();
                var initial=before.section(y).orElseThrow().tag().children().get("block_states");
                var replaced=after.section(y).orElseThrow().tag().children().get("block_states");
                var section=new LinkedHashMap<>(latestSection.tag().children());
                boolean changed=!java.util.Objects.equals(initial,replaced);
                if(changed)section.put("block_states",replaced);
                if(!latestLight){
                    // No latest layer at any height: the exact native
                    // fallback restores the prior complete saved-light cut.
                    var sourceFields=lightSource.section(y).orElseThrow().tag().children();
                    for(String key:List.of("SkyLight","BlockLight")){
                        var tag=sourceFields.get(key);
                        if(tag!=null){section.put(key,tag);changed=true;}
                    }
                }
                sections.add(changed&&!latestLight?new ChunkSectionNbt(new CompoundTag(section)).nativeOrder().tag()
                        :changed?new CompoundTag(section):latestSection.tag());
            }
            lightSource.section(dimension.minSection()+dimension.sections()).ifPresent(s->sections.add(s.tag()));
            fields.put("sections",new ListTag(10,sections));
        }
        for(String key:rebaseLight?(marked?List.of("Heightmaps"):List.of("Heightmaps","PostProcessing","block_ticks","fluid_ticks"))
                :List.of("sections","Heightmaps","PostProcessing","block_ticks","fluid_ticks")){
            var old=before.tag().children().get(key);var replacement=after.tag().children().get(key);
            if(java.util.Objects.equals(old,replacement))continue;
            if(replacement==null)fields.remove(key);else fields.put(key,replacement);
        }
        var rebased=newest.withTag(new CompoundTag(fields));
        if(!rebaseLight||latestLight)return retainsMetadata(newest,rebased)?Optional.of(rebased):Optional.empty();
        // Native fallback adds only the validated prior light tags to the
        // current server image. Retain all other newest metadata as before.
        var plain=new ArrayList<Tag>();
        for(int y=dimension.minSection();y<dimension.minSection()+dimension.sections();y++)
            plain.add(new CompoundTag(withoutLight(rebased.section(y).orElseThrow())));
        var validation=new LinkedHashMap<>(rebased.tag().children());validation.put("sections",new ListTag(10,plain));
        return retainsMetadata(newest,rebased.withTag(new CompoundTag(validation)))?Optional.of(rebased):Optional.empty();
    }

    /** Current native ordinary latest partial write only. Validate the
     * complete saved light cut independently, then apply the unchanged
     * late-source gate to exactly the same interior sans these light tags. */
    private static boolean ordinaryLatestLight(ChunkNbtDocument before,ChunkNbtDocument after,
            ChunkNbtDocument newest,SavedChunkFeed.Dimension dim){
        if(!(dim.minY()==-64&&dim.sections()==24&&dim.hasSky()
                ||dim.minY()==0&&dim.sections()==16))return false;
        if(before.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||after.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||newest.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!LegacyProtoCompletion.lateWritable(before,dim)||!LegacyProtoCompletion.lateWritable(after,dim)
                ||newest.tag().children().containsKey("retrogen"))return false;
        try{
            int min=dim.minSection(),max=min+dim.sections(),last=min-2;
            var plain=new ArrayList<Tag>(dim.sections());
            for(var section:newest.sections()){
                int y=section.y();if(y<=last||y<min-1||y>max)return false;last=y;
                var fields=section.tag().children();
                var block=fields.get("BlockLight");var sky=fields.get("SkyLight");
                if(block!=null&&(!(block instanceof ByteArrayTag b)||b.length()!=2048))return false;
                if(sky!=null&&(!dim.hasSky()||!(sky instanceof ByteArrayTag b)||b.length()!=2048))return false;
                if(y<min||y>=max){
                    if(block==null&&sky==null||!java.util.Set.of("Y","BlockLight","SkyLight").containsAll(fields.keySet()))return false;
                    continue;
                }
                if(y!=min+plain.size())return false;
                plain.add(new CompoundTag(withoutLight(section)));
            }
            if(plain.size()!=dim.sections())return false;
            var fields=new LinkedHashMap<>(newest.tag().children());fields.put("sections",new ListTag(10,plain));
            return LegacyProtoCompletion.lateWritable(newest.withTag(new CompoundTag(fields)),dim);
        }catch(IllegalArgumentException|java.util.NoSuchElementException invalid){return false;}
    }

    private static LinkedHashMap<String,Tag> withoutLight(ChunkSectionNbt section){
        var fields=new LinkedHashMap<>(section.tag().children());fields.remove("SkyLight");fields.remove("BlockLight");
        return fields;
    }

    private static String stage(ChunkNbtDocument doc) {
        return doc.status().orElse("").replace("minecraft:","");
    }

    /** The storage lease checks that no generator-supplied replacement alters save ownership. */
    static boolean retainsMetadata(ChunkNbtDocument before,ChunkNbtDocument after) {
        var a=new LinkedHashMap<>(before.tag().children());var b=new LinkedHashMap<>(after.tag().children());
        for(String key:List.of("sections","Heightmaps","PostProcessing","block_ticks","fluid_ticks")){a.remove(key);b.remove(key);}
        if(!a.equals(b))return false;
        var prior=before.sections();var next=after.sections();
        if(prior.size()!=next.size())return false;
        for(int i=0;i<prior.size();i++){
            var x=new LinkedHashMap<>(prior.get(i).tag().children());var y=new LinkedHashMap<>(next.get(i).tag().children());
            x.remove("block_states");y.remove("block_states");
            if(!x.equals(y))return false;
        }
        return true;
    }

    private static List<Saved> queued(FeatureRegion.TickQueue ticks){
        return ticks.values().stream().map(t->new Saved(t.kind(),new calcite.game.BlockPos(t.pos().x(),t.pos().y(),t.pos().z()),
                0,t.priority())).toList();
    }
}
