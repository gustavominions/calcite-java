package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static calcite.world.StockStructureTemplates.*;

/** Single and list jigsaw elements placed into the center chunk of a fresh feature region. */
final class StructureTemplatePlacement {
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] DIR={"north","east","south","west"};
    private static final int BARRIER=SurfaceAssets.state("minecraft:barrier");
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final StockFeatureCatalog catalog;
    private final FeatureRegion region;
    private final int cx,cz;

    private record BlockAt(FeatureRegion.Pos pos,int state,CompoundTag data) {
        BlockAt(FeatureRegion.Pos pos,int state){this(pos,state,null);}
    }

    StructureTemplatePlacement(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,int cx,int cz){
        this(templates,facts,region,cx,cz,null);
    }
    StructureTemplatePlacement(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,int cx,int cz,StockFeatureCatalog shared){
        this.templates=templates;this.facts=facts;this.region=region;this.cx=cx;this.cz=cz;
        var level=region.level();var bounds=new CarverProviders.Bounds(level.minY(),level.height(),region.seaLevel());
        // Preserve the existing structure-feature bounds for regions whose
        // physical dimension differs from the generation context.
        catalog=shared!=null&&shared.matches(facts,bounds)?shared.forTemplates(templates):new StockFeatureCatalog(facts,bounds,templates);
    }

    void place(StructureStarts.Piece piece,WorldgenRandom random,FeatureRegion.Pos reference) {
        if(piece.id().equals("minecraft:ecp")) {
            endCity(piece.extra(),random);
            return;
        }
        if(piece.id().equals("minecraft:wmp")) {
            mansion(piece.extra(),random);
            return;
        }
        if(piece.id().equals("minecraft:nefos"))
            throw new IllegalArgumentException("Nether fossil placement requires the world seed");
        if(!piece.id().equals("minecraft:jigsaw"))
            throw new UnsupportedOperationException("structure piece placement is not supported: "+piece.id());
        var data=piece.extra();
        int x=integer(data.get("PosX")),y=integer(data.get("PosY")),z=integer(data.get("PosZ"));
        String name=string(data.get("rotation"));
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(name)) turn=i;
        if(turn<0) throw new IllegalArgumentException("unknown jigsaw rotation "+name);
        boolean ignore=data.get("liquid_settings") instanceof StringTag s&&s.value().equals("ignore_waterlogging");
        element(compound(data.get("pool_element")),x,y,z,turn,ignore,random,reference);
    }

    private void mansion(Map<String,Tag> data,WorldgenRandom random) {
        int x=integer(data.get("TPX")),y=integer(data.get("TPY")),z=integer(data.get("TPZ"));
        int turn=turn(string(data.get("Rot")));
        int mirror=switch(string(data.get("Mi"))) {
            case "NONE"->0;case "LEFT_RIGHT"->1;case "FRONT_BACK"->2;
            default->throw new IllegalArgumentException("invalid mansion mirror");
        };
        var template=templates.template("minecraft:woodland_mansion/"+string(data.get("Template")));
        if(template.palettes().isEmpty())return;
        int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
        var blocks=new ArrayList<BlockAt>();
        var markers=new ArrayList<Map.Entry<FeatureRegion.Pos,String>>();
        for(var block:template.placementPalette(palette,facts)) {
            int mx=mirror==2?-block.x():block.x(),mz=mirror==1?-block.z():block.z();
            int[] at=StructureStarts.transform(mx,mz,turn,0,0);
            int bx=x+at[0],by=y+block.y(),bz=z+at[1];
            if(!inside(bx,by,bz))continue;
            var pos=new FeatureRegion.Pos(bx,by,bz);
            if(FeatureFacts.block(block.state()).equals("minecraft:structure_block")) {
                if(block.data()!=null&&block.data().children().get("mode") instanceof StringTag mode
                        &&mode.value().equals("DATA")&&block.data().children().get("metadata") instanceof StringTag marker)
                    markers.add(Map.entry(pos,marker.value()));
                continue;
            }
            int state=StockBlockTransforms.rotate(StockBlockTransforms.mirror(block.state(),mirror),turn);
            blocks.add(new BlockAt(pos,state,block.data()));
        }
        placeBlocks(blocks,random,2,true);
        for(var marker:markers) {
            var at=marker.getKey();String name=marker.getValue();
            if(name.startsWith("Chest")) {
                if(FeatureFacts.block(region.state(at)).equals("minecraft:chest"))continue;
                int state=SurfaceAssets.state("minecraft:chest");
                String facing=switch(name) {
                    case "ChestWest"->"west";case "ChestEast"->"east";case "ChestSouth"->"south";
                    case "ChestNorth"->"north";default->null;
                };
                if(facing!=null)state=StockBlockTransforms.rotate(FeatureFacts.property(state,"facing",facing),turn);
                region.set(at,state,2);
                if(region.blockEntity(at,"minecraft:chest"))region.lootChest(at,"minecraft:chests/woodland_mansion",random.nextLong());
            } else {
                String mob=switch(name) {
                    case "Mage"->"minecraft:evoker";case "Warrior"->"minecraft:vindicator";
                    case "Group of Allays"->"minecraft:allay";default->null;
                };
                if(mob==null)continue;
                int count=mob.equals("minecraft:allay")?region.regionRandom().nextInt(3)+1:1;
                for(int i=0;i<count;i++)StockStructureMobs.spawnMansionMarker(region,at,mob);
                region.set(at,SurfaceAssets.state("minecraft:air"),2);
            }
        }
    }

    private static int turn(String rotation) {
        for(int i=0;i<TURNS.length;i++)if(TURNS[i].equals(rotation))return i;
        throw new IllegalArgumentException("invalid structure rotation "+rotation);
    }

    void netherFossil(StructureStarts.Piece piece,WorldgenRandom random,long seed) {
        var data=piece.extra();
        int x=integer(data.get("TPX")),y=integer(data.get("TPY")),z=integer(data.get("TPZ"));
        int turn=turn(string(data.get("Rot")));
        var template=templates.template(string(data.get("Template")));
        if(!template.palettes().isEmpty()) {
            int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
            var blocks=new ArrayList<BlockAt>();
            for(var b:template.placementPalette(palette,facts)) {
                String kind=FeatureFacts.block(b.state());
                if(kind.equals("minecraft:air")||kind.equals("minecraft:structure_block"))continue;
                int[] at=StructureStarts.transform(b.x(),b.z(),turn,0,0);
                var pos=new FeatureRegion.Pos(x+at[0],y+b.y(),z+at[1]);
                if(region.canWrite(pos))blocks.add(new BlockAt(pos,rotate(b.state(),turn),b.data()));
            }
            placeBlocks(blocks,random,2,true);
            for(var entity:template.entityAnchors()) {
                int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
                if(region.canWrite(new FeatureRegion.Pos(x+at[0],y+entity.y(),z+at[1])))
                    StockTemplateEntities.place(entity,region,x,y,z,turn);
            }
        }
        var box=piece.box();
        int mx=box.minX()+(box.maxX()-box.minX()+1)/2,my=box.minY()+(box.maxY()-box.minY()+1)/2,
                mz=box.minZ()+(box.maxZ()-box.minZ()+1)/2;
        long positional=WorldgenRandom.legacy(seed).nextLong();
        var ghast=WorldgenRandom.legacy(positional^WorldgenRandom.positionSeed(mx,my,mz));
        if(ghast.nextFloat()>=.5f)return;
        int gx=box.minX()+ghast.nextInt(box.maxX()-box.minX()+1),gz=box.minZ()+ghast.nextInt(box.maxZ()-box.minZ()+1);
        var pos=new FeatureRegion.Pos(gx,box.minY(),gz);
        if(region.canWrite(pos)&&ChunkProperties.vanilla26_4_1().air(region.state(pos)))
            region.set(pos,rotate(SurfaceAssets.state("minecraft:dried_ghast"),ghast.nextInt(4)),2);
    }

    private void endCity(Map<String,Tag> data,WorldgenRandom random) {
        int x=integer(data.get("TPX")),y=integer(data.get("TPY")),z=integer(data.get("TPZ"));
        String rotation=string(data.get("Rot"));
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(rotation)) turn=i;
        if(turn<0) throw new IllegalArgumentException("unknown End city rotation "+rotation);
        boolean overwrite=data.get("OW") instanceof ByteTag flag&&flag.value()!=0;
        String templateName=string(data.get("Template"));
        var template=templates.template("minecraft:end_city/"+templateName);
        if(template.palettes().isEmpty()) return;
        int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
        var blocks=new ArrayList<BlockAt>();
        var markers=new ArrayList<Map.Entry<FeatureRegion.Pos,String>>();
        var jigs=new ArrayList<BlockAt>();
        for(var block:template.placementPalette(palette,facts)) {
            int[] xz=StructureStarts.transform(block.x(),block.z(),turn,0,0);
            int bx=x+xz[0],by=y+block.y(),bz=z+xz[1],state=block.state();
            if(!inside(bx,by,bz)) continue;
            String kind=FeatureFacts.block(state);
            if(kind.equals("minecraft:structure_block")) {
                if(block.data()!=null&&block.data().children().get("mode") instanceof StringTag mode&&mode.value().equals("DATA")
                        &&block.data().children().get("metadata") instanceof StringTag marker)
                    markers.add(Map.entry(new FeatureRegion.Pos(bx,by,bz),marker.value()));
                continue;
            }
            if(!overwrite&&kind.equals("minecraft:air")) continue;
            var pos=new FeatureRegion.Pos(bx,by,bz);
            var placed=new BlockAt(pos,rotate(state,turn),block.data());
            blocks.add(placed);
            if(kind.equals("minecraft:jigsaw"))jigs.add(placed);
        }
        // End city templates explicitly ignore template entities.
        placeBlocks(blocks,random,2,true);
        for(var marker:markers) {
            var at=marker.getKey();String name=marker.getValue();
            if(name.startsWith("Chest")) {
                var chest=at.move(0,-1,0);
                if(inside(chest.x(),chest.y(),chest.z())&&region.blockEntity(chest,"minecraft:chest"))
                    region.lootChest(chest,"minecraft:chests/end_city_treasure",random.nextLong());
            } else if(name.startsWith("Sentry"))StockStructureMobs.spawnEndCitySentry(region,at);
            else if(name.startsWith("Elytra")) {
                if(!templateName.equals("ship"))throw new UnsupportedOperationException("non-ship elytra marker");
                int[] directions={3,4,2,5},dx={0,-1,0,1},dz={1,0,-1,0};
                int facing=directions[turn];
                var tags=StockStructureMobs.freshEntity("minecraft:item_frame",at.x()+.5-.46875*dx[turn],
                        at.y()+.5,at.z()+.5-.46875*dz[turn],90f*turn);
                tags.put("block_pos",new calcite.wire.NbtCodec.IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
                var item=new HashMap<String,Tag>();
                item.put("id",new StringTag("minecraft:elytra"));
                item.put("count",new calcite.wire.NbtCodec.IntTag(1));
                tags.put("Item",new CompoundTag(item));
                tags.put("ItemRotation",new ByteTag((byte)0));
                tags.put("ItemDropChance",new calcite.wire.NbtCodec.FloatTag(1));
                tags.put("Facing",new ByteTag((byte)facing));
                tags.put("Invisible",new ByteTag((byte)0));tags.put("Fixed",new ByteTag((byte)0));
                region.addParkedEndCityElytraFrame(at,new CompoundTag(tags));
            }
        }
        for(var jig:jigs)if(jig.data!=null&&jig.data.children().get("final_state") instanceof StringTag text) {
            var state=BlockStateSyntax.parse(VanillaWorldRegistries.v26_4_1(),text.value(),false);
            region.set(jig.pos,state.state(),3);
        }
    }

    private boolean element(CompoundTag element,int x,int y,int z,int turn,boolean ignoreWater,WorldgenRandom random,
                            FeatureRegion.Pos reference) {
        var fields=element.children();
        String kind=string(fields.get("element_type"));
        switch(kind) {
            case "minecraft:empty_pool_element" -> { return true; }
            case "minecraft:feature_pool_element" -> {
                Tag feature=fields.get("feature");
                Object definition=feature instanceof StringTag s?s.value():FeaturePoolData.decode(feature);
                var placed=PlacedBlockFeature.withStockCatalog(definition,catalog);
                return placed.place(region,random,new FeatureRegion.Pos(x,y,z));
            }
            case "minecraft:list_pool_element" -> {
                for(Tag child:list(fields.get("elements")))
                    if(!element(compound(child),x,y,z,turn,ignoreWater,random,reference))return false;
                return true;
            }
            case "minecraft:single_pool_element", "minecraft:legacy_single_pool_element" -> { }
            default -> throw new UnsupportedOperationException("unsupported jigsaw element "+kind);
        }
        boolean legacy=kind.equals("minecraft:legacy_single_pool_element");
        boolean rigid=string(fields.get("projection")).equals("rigid");
        boolean water=fields.get("override_liquid_settings") instanceof StringTag liquid
                ? liquid.value().equals("apply_waterlogging") : !ignoreWater;
        Tag processorId=fields.get("processors"),location=fields.get("location");
        var program=processorId instanceof StringTag s?templates.processorProgram(s.value(),facts,region):null;
        StockStructureTemplates.Template villageTemplate=null;
        boolean ordinaryVillageWater=water&&!fields.containsKey("override_liquid_settings");
        if(program==null&&processorId instanceof StringTag s&&templates.villageProcessorCandidate(s.value(),location,legacy,rigid,ordinaryVillageWater,region)){
            villageTemplate=templates.template(((StringTag)location).value());
            program=templates.villageProcessorProgram(s.value(),location,legacy,rigid,ordinaryVillageWater,villageTemplate,facts,region);
        }
        var processors=program==null?processors(processorId):List.<Map<?,?>>of();
        var processing=new StockStructureProcessors(facts,region);
        String templateName=string(location);
        var template=villageTemplate==null?templates.template(templateName):villageTemplate;
        if(template.palettes().isEmpty()||template.sizeX()<1||template.sizeY()<1||template.sizeZ()<1)return false;
        int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
        if(template.palettes().get(palette).isEmpty()&&template.entityAnchors().isEmpty())return false;
        var blocks=new ArrayList<BlockAt>();
        var candidates=new ArrayList<StockStructureProcessors.Entry>();
        boolean capped=program==null?processors.stream().anyMatch(StockStructureProcessors::capped):program.capped();
        for(var block:template.placementPalette(palette,facts)) {
            int[] xz=StructureStarts.transform(block.x(),block.z(),turn,0,0);
            int bx=x+xz[0],by=y+block.y(),bz=z+xz[1],state=block.state();
            // processBlock receives only entries in the initial placement bounds.
            if(!capped&&!inside(bx,by,bz)) continue;
            if(!legacy&&FeatureFacts.block(state).equals("minecraft:structure_block")) continue;
            CompoundTag data=block.data();
            if(FeatureFacts.block(state).equals("minecraft:jigsaw")) {
                if(block.data()==null) throw new UnsupportedOperationException("jigsaw without final state");
                var finalState=block.data().children().get("final_state");
                String text=finalState instanceof StringTag s?s.value():"minecraft:air";
                var parsed=BlockStateSyntax.parse(VanillaWorldRegistries.v26_4_1(),text,false);
                if(parsed.cursor()!=text.length()) throw new IllegalArgumentException("invalid jigsaw final state");
                state=parsed.state();
                data=null;
                if(FeatureFacts.block(state).equals("minecraft:structure_void")) continue;
            }
            var placed=new StockStructureProcessors.Block(bx,by,bz,state,data);
            if(program!=null)placed=program.apply(placed,block.y(),reference.x(),reference.y(),reference.z(),region,null);
            else for(var p:processors) {
                if(StockStructureProcessors.capped(p))continue;
                placed=processing.apply(p,placed,block.y(),reference.x(),reference.y(),reference.z());
                if(placed==null)break;
            }
            if(placed==null)continue;
            if(!rigid) {
                int projectedY=region.height(WorldChunk.Heightmap.WORLD_SURFACE_WG,placed.x(),placed.z())-1+block.y();
                placed=new StockStructureProcessors.Block(placed.x(),projectedY,placed.z(),placed.state(),placed.data());
            }
            String result=FeatureFacts.block(placed.state());
            if(legacy&&(result.equals("minecraft:air")||result.equals("minecraft:structure_block")))continue;
            candidates.add(new StockStructureProcessors.Entry(placed,block.y()));
        }
        if(program!=null)program.finish(candidates,x,y,z,reference,region,null);
        else processing.finish(processors,candidates,x,y,z,reference,null);
        for(var entry:candidates) {
            var placed=entry.block();
            int bx=placed.x(),by=placed.y(),bz=placed.z(),state=placed.state();
            CompoundTag data=placed.data();
            if(!inside(bx,by,bz)) continue;
            state=rotate(state,turn);
            var pos=new FeatureRegion.Pos(bx,by,bz);
            blocks.add(new BlockAt(pos,state,data));
        }
        // Jigsaw elements use known shape and client-update flags.
        placeBlocks(blocks,random,18,water);
        for(var entity:template.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
            if(!inside(x+at[0],y+entity.y(),z+at[1]))continue;
            if(StockStructureMobs.villageZombieTemplate(templateName))
                StockTemplateEntities.placeVillageZombie(entity,region,x,y,z,turn,templateName);
            else StockTemplateEntities.place(entity,region,x,y,z,turn,true,templateName.startsWith("minecraft:bastion/"));
        }
        return true;
    }

    private void placeBlocks(List<BlockAt> blocks,WorldgenRandom random,int flags,boolean waterlogging) {
        var liquids=waterlogging?new StockTemplateFluids(region):null;
        var joins=(flags&16)==0?new StockTemplateJoins(region,flags):null;
        for(var block:blocks) {
            int previous=liquids==null?FeatureRegion.AIR:region.state(block.pos);
            placeBlock(block,random,flags);
            if(liquids!=null) liquids.placed(block.pos,block.state,previous);
            if(joins!=null) joins.placed(block.pos);
        }
        if(liquids!=null) liquids.refill();
        if(joins!=null) joins.finish();
    }

    private void placeBlock(BlockAt block,WorldgenRandom random,int flags) {
        if(facts.blockEntity(block.state))StockTemplateBlockEntities.kind(block.state,block.data);
        if(block.data!=null)region.set(block.pos,BARRIER,820);
        if(!region.set(block.pos,block.state,flags))
            throw new UnsupportedOperationException("structure write outside the feature region");
        if(facts.blockEntity(block.state)) {
            region.templateEntity(block.pos,block.state,block.data,random);
        }
    }

    private boolean inside(int x,int y,int z) {
        return (x>>4)==cx&&(z>>4)==cz&&y>=region.level().minY()+1&&y<region.level().topExclusive();
    }

    private List<Map<?,?>> processors(Tag value) {
        if(value instanceof StringTag s&&s.value().equals("minecraft:empty")) return List.of();
        Object raw=value instanceof StringTag s?templates.processors(s.value()):Map.of("processors",list(value instanceof CompoundTag c
                ? c.children().get("processors") : value));
        var map=SurfaceAssets.map(raw);
        var result=new ArrayList<Map<?,?>>();
        for(var entry:ClimateRouter.list(map.get("processors"))) {
            result.add(SurfaceAssets.map(entry));
        }
        return List.copyOf(result);
    }

    static int rotate(int state,int turn) {
        return StockBlockTransforms.rotate(state,turn);
    }
}
