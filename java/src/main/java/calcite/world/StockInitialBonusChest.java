package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Detached initial bonus feature over the exclusively owned stock columns. */
final class StockInitialBonusChest {
    @FunctionalInterface interface Load { SavedChunkFeed.LoadedChunk at(ChunkPos pos) throws IOException; }
    @FunctionalInterface interface Save {
        void write(ChunkPos pos, ChunkNbtDocument before, ChunkNbtDocument after) throws IOException;
    }
    private StockInitialBonusChest() {}

    static void place(BlockPos spawn, FeatureFacts facts, Load load, Save save, Random random) throws IOException {
        var origin=spawn.chunk();
        var home=load.at(origin);
        int[] xs=new int[16],zs=new int[16];
        for(int i=0;i<16;i++){xs[i]=(origin.x()<<4)+i;zs[i]=(origin.z()<<4)+i;}
        shuffle(xs,random);shuffle(zs,random);
        var properties=ChunkProperties.vanilla26_4_1();
        BlockPos chest=null;
        search: for(int x:xs)for(int z:zs){
            int y=home.world().height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x&15,z&15);
            if(y>=home.world().maxYExclusive())continue;
            int state=home.world().block(x&15,y,z&15);
            var pos=new BlockPos(x,y,z);
            if((properties.air(state)||facts.collisionEmpty(state))&&!home.entityPositions().contains(pos)){
                chest=pos;break search;
            }
        }
        if(chest==null)return;
        var columns=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(int x=origin.x()-1;x<=origin.x()+1;x++)for(int z=origin.z()-1;z<=origin.z()+1;z++){
            var at=new ChunkPos(x,z);
            columns.put(at,at.equals(origin)?home:load.at(at));
        }
        var states=LightStates.vanilla26_4_1();
        var sources=new HashMap<ChunkPos,SkyLightSources>();
        for(var c:columns.values()){
            var source=new SkyLightSources(c.world(),states);
            source.fillFrom();sources.put(c.position(),source);
        }
        var light=new WorldLighting(home.world().minY(),home.world().sectionCount(),true,states,
                at->columns.containsKey(at)?columns.get(at).world():null,sources::get);
        light.initializeArrivals(columns.values().stream().map(c->
                new WorldLighting.Arrival(c.position(),true,c.block(),c.sky())).toList(),List.copyOf(columns.keySet()));
        light.runLightUpdates();
        var touched=new HashMap<ChunkPos,Set<Integer>>();
        var lit=new HashMap<ChunkPos,Set<Integer>>();
        var batch=new LightUpdateBatch(light,run->{
            var sections=new ArrayList<>(run.block().changed());
            run.sky().ifPresent(s->sections.addAll(s.changed()));
            for(var s:sections){
                var at=new ChunkPos(s.x(),s.z());
                if(columns.containsKey(at))lit.computeIfAbsent(at,k->new HashSet<>()).add(s.y());
            }
        });
        int chestState=SurfaceAssets.state("minecraft:chest"),torch=SurfaceAssets.state("minecraft:torch");
        edit(chest,chestState,light,batch,touched);
        for(int[] d:new int[][]{{0,-1},{1,0},{0,1},{-1,0}}){
            var p=new BlockPos(chest.x()+d[0],chest.y(),chest.z()+d[1]);
            var col=columns.get(p.chunk());
            if(col==null||p.y()<=col.world().minY()||p.y()>=col.world().maxYExclusive()
                    ||col.entityPositions().contains(p))continue;
            int below=col.world().block(p.x()&15,p.y()-1,p.z()&15);
            int old=col.world().block(p.x()&15,p.y(),p.z()&15);
            if(!BlockEntityStates.hasBlockEntity(old)&&facts.sturdyCenter(below,1))
                edit(p,torch,light,batch,touched);
        }
        batch.finishStep();
        long lootSeed=random.nextLong();
        var registry=VanillaWorldRegistries.v26_4_1();
        for(var at:columns.keySet()){
            if(!touched.containsKey(at)&&!lit.containsKey(at))continue;
            var col=columns.get(at);
            var doc=col.originalDocument();
            var edits=doc.editSections();
            var sections=new HashSet<>(touched.getOrDefault(at,Set.of()));
            sections.addAll(lit.getOrDefault(at,Set.of()));
            int bottom=col.world().minY()>>4;
            for(int y:sections){
                if(y<bottom-1||y>bottom+col.world().sectionCount())continue;
                var old=edits.section(y);
                var section=old.orElseGet(()->ChunkSectionNbt.create(y));
                if(touched.getOrDefault(at,Set.of()).contains(y))
                    section=col.world().copySectionPalettes(section,registry.blockStates(),registry.biomes());
                if(lit.getOrDefault(at,Set.of()).contains(y)){
                    var loc=new LightSectionTopology.Section(at.x(),y,at.z());
                    var block=light.dataForPacket(false,loc).filter(l->!l.isEmpty()).orElse(null);
                    var sky=light.dataForPacket(true,loc).filter(l->!l.isEmpty()).orElse(null);
                    section=section.withLight(false,block).withLight(true,sky);
                    if(old.isEmpty()&&!touched.getOrDefault(at,Set.of()).contains(y)&&block==null&&sky==null)continue;
                }
                edits.replace(section);
            }
            doc=edits.finish();
            var fields=new LinkedHashMap<String,Tag>(doc.tag().children());
            if(touched.containsKey(at)){
                var heights=new LinkedHashMap<String,Tag>();
                if(fields.get("Heightmaps") instanceof CompoundTag h)heights.putAll(h.children());
                for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                        WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                    heights.put(kind.name(),new LongArrayTag(col.world().heightWords(kind)));
                fields.put("Heightmaps",new CompoundTag(heights));
            }
            if(at.equals(origin)){
                var entities=new ArrayList<Tag>();
                if(fields.get("block_entities") instanceof ListTag list)entities.addAll(list.elements());
                var entity=new LinkedHashMap<String,Tag>();
                entity.put("id",new StringTag("minecraft:chest"));
                entity.put("x",new IntTag(chest.x()));entity.put("y",new IntTag(chest.y()));entity.put("z",new IntTag(chest.z()));
                entity.put("LootTable",new StringTag("minecraft:chests/spawn_bonus_chest"));
                if(lootSeed!=0)entity.put("LootTableSeed",new LongTag(lootSeed));
                entities.add(new CompoundTag(entity));
                fields.put("block_entities",new ListTag(10,entities));
            }
            save.write(at,col.originalDocument(),doc.withTag(new CompoundTag(fields)));
        }
    }

    private static void edit(BlockPos p,int state,WorldLighting light,LightUpdateBatch batch,
                             Map<ChunkPos,Set<Integer>> touched) {
        batch.addTask(()->{
            if(light.editBlock(p,state)>=0)
                touched.computeIfAbsent(p.chunk(),k->new HashSet<>()).add(p.sectionY());
        });
    }
    private static void shuffle(int[] values,Random random){
        for(int n=values.length;n>1;n--){
            int j=random.nextInt(n),old=values[n-1];values[n-1]=values[j];values[j]=old;
        }
    }
}
