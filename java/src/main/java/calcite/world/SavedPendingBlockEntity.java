package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Stock waiting rows and bounded active saved fields, without ticker or custom codec execution. */
public final class SavedPendingBlockEntity {
    private SavedPendingBlockEntity() {}
    private static final Set<String> MARKER=Set.of("x","y","z","id");
    private static final Set<String> PACKED=Set.of("x","y","z","id","keepPacked");

    private static final Set<String> CONTAINERS=Set.of("minecraft:chest","minecraft:trapped_chest","minecraft:barrel",
            "minecraft:dispenser","minecraft:dropper");
    private static final Set<String> SAVED=Set.of("x","y","z","id","keepPacked","components","Items","LootTable","LootTableSeed");
    private static final Set<String> STACK=Set.of("Slot","id","count");

    private static boolean plainContents(Map<String,Tag> fields){
        if(!SAVED.containsAll(fields.keySet())||fields.containsKey("components")
                &&!(fields.get("components") instanceof CompoundTag c&&c.children().isEmpty()))return false;
        if(fields.get("Items") instanceof ListTag items){
            if(items.elements().size()>4096)return false;
            for(var item:items.elements())if(!(item instanceof CompoundTag stack)||!STACK.containsAll(stack.children().keySet()))
                return false;
        }else if(fields.containsKey("Items"))return false;
        return true;
    }

    private static CompoundTag row(ChunkNbtDocument doc,boolean requirePacked){
        if(!(doc.tag().children().get("block_entities") instanceof ListTag list)||list.elements().size()!=1)return null;
        return row(doc,list.elements().getFirst(),requirePacked);
    }

    private static CompoundTag row(ChunkNbtDocument doc,Tag candidate,boolean requirePacked){
        if(!(candidate instanceof CompoundTag tag))return null;
        var f=tag.children();
        if(!(f.get("id") instanceof StringTag id))return null;
        if(id.value().equals("DUMMY")){
            if(!MARKER.equals(f.keySet())&&!PACKED.equals(f.keySet()))return null;
        }else if(!CONTAINERS.contains(id.value())||!plainContents(f))return null;
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag)||!(f.get("z") instanceof IntTag z)
                ||(x.value()>>4)!=doc.position().x()||(z.value()>>4)!=doc.position().z())return null;
        if(f.containsKey("keepPacked")&&!(f.get("keepPacked") instanceof ByteTag))return null;
        if(requirePacked&&(!(f.get("keepPacked") instanceof ByteTag packed)||packed.value()==0))return null;
        return tag;
    }

    private static String type(int state){
        var reg=VanillaWorldRegistries.v26_4_1();
        String type=StockTemplateBlockEntities.typeForStockBlock(reg.blockType(state));
        if(type==null)return null;
        return switch(type){
            case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:dispenser","minecraft:dropper",
                 "minecraft:enchanting_table","minecraft:banner","minecraft:comparator" -> type;
            default -> null;
        };
    }

    static boolean supportsProto(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        var row=row(doc,false);
        if(row==null)return false;
        var f=row.children();int y=((IntTag)f.get("y")).value();
        if(y<dim.minY()||y>=dim.maxY())return false;
        try{
            var r=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=doc.section(y>>4).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,r));
            if(palette.isEmpty())return false;
            String type=type(palette.get().get(((IntTag)f.get("x")).value()&15,y&15,((IntTag)f.get("z")).value()&15));
            return type!=null&&ownFields(type,row)!=null;
        }catch(IllegalArgumentException malformed){return false;}
    }

    // Existing native stock placement owners author these ordinary loot
    // tables. No arbitrary inline, foreign or unverified table is admitted.
    private static final Set<String> RETAINED_STRUCTURE_LOOT=Set.of(
            "minecraft:chests/desert_pyramid","minecraft:chests/jungle_temple","minecraft:chests/jungle_temple_dispenser",
            "minecraft:chests/buried_treasure","minecraft:chests/igloo_chest","minecraft:chests/woodland_mansion",
            "minecraft:chests/shipwreck_map","minecraft:chests/shipwreck_treasure","minecraft:chests/shipwreck_supply",
            "minecraft:chests/underwater_ruin_big","minecraft:chests/underwater_ruin_small","minecraft:chests/simple_dungeon",
            "minecraft:chests/spawn_bonus_chest","minecraft:chests/stronghold_corridor","minecraft:chests/stronghold_crossing",
            "minecraft:chests/stronghold_library","minecraft:chests/abandoned_mineshaft","minecraft:chests/end_city_treasure");

    // Typed canonical decorative/display rows already supported by the
    // existing FULL pending codec. Do not add DUMMY constructors, active
    // cooking/transfer, sensor, spawner, custom or ticking cursor owners.
    private static final Set<String> RETAINED_DISPLAY_ROWS=Set.of(
            "minecraft:sign","minecraft:hanging_sign","minecraft:banner","minecraft:comparator",
            "minecraft:daylight_detector","minecraft:decorated_pot","minecraft:lectern",
            "minecraft:chiseled_bookshelf","minecraft:shelf");

    /** The positive old terminal source may retain an all-or-none bounded
     * list of already packed ordinary stock container/display rows. Validate the
     * existing loaded field codec against the actual saved block palette.
     * There is no materialization, pending activation, or new live type. */
    static Optional<ListTag> retainedPackedRows(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,boolean decorated){
        if(!(doc.tag().children().get("block_entities") instanceof ListTag list)||list.elementType()!=10
                ||list.elements().isEmpty()||list.elements().size()>1024||SavedPostProcessing.hasMarks(doc))return Optional.empty();
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        var byPlace=new HashMap<FeatureRegion.Pos,CompoundTag>();
        var pending=new GeneratedBlockEntityOrder.PendingPositions();
        var palettes=new HashMap<Integer,RuntimePalette>();
        ChunkNbtDocument fullCodecView=null;
        try{
            for(var candidate:list.elements()){
                var tag=row(doc,candidate,true);
                boolean display=tag==null;
                if(display){
                    if(!(candidate instanceof CompoundTag c)||!(c.children().get("id") instanceof StringTag id)
                            ||!RETAINED_DISPLAY_ROWS.contains(id.value()))return Optional.empty();
                    // Typed codecs already require current FULL. This local
                    // metadata view only checks the existing value decoder;
                    // it is never handed to the live owner or saved.
                    if(fullCodecView==null){
                        var fields=new LinkedHashMap<>(doc.tag().children());
                        fields.put("status",new StringTag("minecraft:full"));
                        fullCodecView=doc.withTag(new CompoundTag(fields));
                    }
                    // Native authored pot loot is retained-only metadata:
                    // never admit it through the existing live pending lane.
                    if(id.value().equals("minecraft:decorated_pot")&&c.children().containsKey("LootTable")){
                        var pos=position(c);
                        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))
                                ||pos==null||!pos.chunk().equals(doc.position()))return Optional.empty();
                        tag=c;
                    }else tag=typedPackedRow(fullCodecView,candidate);
                    if(tag==null)return Optional.empty();
                }
                var f=tag.children();var pos=position(tag);
                if(pos==null||pos.y()<dim.minY()||pos.y()>=dim.maxY()
                        ||!new ByteTag((byte)1).equals(f.get("keepPacked")))return Optional.empty();
                var at=new FeatureRegion.Pos(pos.x(),pos.y(),pos.z());
                if(byPlace.putIfAbsent(at,tag)!=null)return Optional.empty();
                var palette=palettes.computeIfAbsent(pos.y()>>4,
                        y->doc.section(y).flatMap(sec->sec.palette(RuntimePalette.Kind.BLOCK_STATES,registry)).orElseThrow());
                int state=palette.get(pos.x()&15,pos.y()&15,pos.z()&15);
                if(display){
                    if(!retainedDisplayFields(fullCodecView,tag,state))return Optional.empty();
                }else{
                    String type=type(state);
                    if(type==null||!CONTAINERS.contains(type))return Optional.empty();
                    var saved=ownFields(type,tag);
                    if(saved==null)return Optional.empty();
                    if(!new StringTag("DUMMY").equals(f.get("id"))){
                        // Ordinary persisted typed rows are canonical already;
                        // do not silently normalize items, names or loot fields.
                        var own=retainedOwnFields(f);
                        if(!own.equals(saved)||own.get("LootTable") instanceof StringTag table
                                &&!RETAINED_STRUCTURE_LOOT.contains(table.value())
                                &&!StockTemplateLootStubs.matches(state,table.value()))return Optional.empty();
                    }
                }
                pending.put(at);
            }
            // Native lit_as_saved retains PackedRest as read. Native saved
            // RegionChunk -> saved_block_entities rebuilds the pending map,
            // LevelChunk's reserved putAll map and save-position set.
            if(!decorated)return Optional.of(list);
            var ordered=new ArrayList<Tag>();
            for(var at:GeneratedBlockEntityOrder.save(null,pending,Set.of()))ordered.add(byPlace.get(at));
            return Optional.of(new ListTag(10,ordered));
        }catch(IllegalArgumentException|NoSuchElementException invalid){return Optional.empty();}
    }

    private static Map<String,Tag> retainedOwnFields(Map<String,Tag> row){
        var own=new HashMap<>(row);
        for(String field:List.of("id","x","y","z","keepPacked","components"))own.remove(field);
        return own;
    }

    /** The real saved block must own the exact existing typed codec. Keep
     * only canonical values and coherent ordinary analog/display state;
     * decoded metadata is temporary and the packed source stays untouched. */
    private static boolean retainedDisplayFields(ChunkNbtDocument full,CompoundTag row,int state){
        var fields=row.children();
        String id=((StringTag)fields.get("id")).value();
        if(!id.equals(loadedPendingType(state)))return false;
        // The only authored randomizable decorated-pot stub is an existing
        // saved type. Preserve its canonical own data without entering the
        // loaded pending/live resolver (which still refuses loot pots).
        if(id.equals("minecraft:decorated_pot")&&fields.containsKey("LootTable"))
            return retainedTemplateLootPot(row,state);
        var loaded=resolveAtState(full,row,state);
        if(loaded.isEmpty()||!retainedOwnFields(fields).equals(retainedOwnFields(loaded.orElseThrow().children())))return false;
        if(id.equals("minecraft:comparator")){
            if(!(fields.get("OutputSignal") instanceof IntTag n)||n.value()<0||n.value()>15)return false;
        }else if(id.equals("minecraft:chiseled_bookshelf")){
            if(!(fields.get("last_interacted_slot") instanceof IntTag last)||last.value()<-1||last.value()>5
                    ||!(fields.get("Items") instanceof ListTag list))return false;
            var held=new boolean[6];
            for(var raw:list.elements()){
                if(!(raw instanceof CompoundTag stack)||!(stack.children().get("Slot") instanceof ByteTag slot)
                        ||slot.value()<0||slot.value()>=held.length)return false;
                held[slot.value()]=true;
            }
            String text=VanillaWorldRegistries.v26_4_1().commandText(state);
            for(int i=0;i<held.length;i++)if(!text.contains("slot_"+i+"_occupied="+held[i]))return false;
        }
        return true;
    }

    private static boolean retainedTemplateLootPot(CompoundTag row,int state){
        var fields=row.children();
        if(!(fields.get("LootTable") instanceof StringTag table)||!StockTemplateLootStubs.matches(state,table.value())
                ||fields.containsKey("components")&&!(fields.get("components") instanceof CompoundTag c&&c.children().isEmpty())
                ||!allPlainSherds(fields.get("sherds"),true))return false;
        var own=retainedOwnFields(fields);
        if(!Set.of("LootTable","LootTableSeed","sherds").containsAll(own.keySet()))return false;
        return own.equals(BlockEntitySaveOracle.readPendingContainer("minecraft:decorated_pot",fields));
    }

    static void writePacked(Map<String,Tag> fields,ChunkNbtDocument source){
        var f=new HashMap<>(Objects.requireNonNull(row(source,false)).children());
        f.put("keepPacked",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(f))));
    }

    public static boolean waiting(ChunkNbtDocument doc){
        return doc.tag().children().get("block_entities") instanceof ListTag rows
                &&rows.elements().stream().anyMatch(candidate->row(doc,candidate,true)!=null||typedPackedRow(doc,candidate)!=null);
    }

    private static final Set<String> FRESH_FULL=Set.of("minecraft:hopper","minecraft:shulker_box",
            "minecraft:furnace","minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand","minecraft:campfire",
            "minecraft:chiseled_bookshelf","minecraft:shelf","minecraft:lectern","minecraft:decorated_pot",
            "minecraft:sculk_sensor","minecraft:calibrated_sculk_sensor","minecraft:daylight_detector","minecraft:sculk_catalyst");

    /** Ordinary loaded stock bodies have a distinct
     * waiting path: unlike DUMMY, their saved fields (even missing totals)
     * go through the loaded codec. Do not admit unsupported fields into a
     * path that would discard them on save, or extend the proto row reader. */
    private static final Set<String> FULL_LOADED_PACKED=Set.of("minecraft:hopper","minecraft:shulker_box","minecraft:furnace",
            "minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand","minecraft:campfire",
            "minecraft:comparator","minecraft:chiseled_bookshelf","minecraft:shelf",
            "minecraft:decorated_pot","minecraft:sculk_sensor","minecraft:calibrated_sculk_sensor","minecraft:lectern","minecraft:banner","minecraft:daylight_detector","minecraft:sculk_catalyst","minecraft:sign","minecraft:hanging_sign");
    private static final Set<String> TYPED_META=Set.of("id","x","y","z","keepPacked","components","Items");
    private static boolean namedStockContainer(String id,Map<String,Tag> fields){
        return fields.containsKey("CustomName")&&(CONTAINERS.contains(id)||
                id.equals("minecraft:hopper")||id.equals("minecraft:shulker_box")||HEAT_STATIONS.contains(id)||BREWING.equals(id));
    }
    private static StringTag literalName(Tag raw){
        if(raw instanceof CompoundTag c&&LITERAL.equals(c.children().keySet()))raw=c.children().get("text");
        return raw instanceof StringTag name&&name.value().length()<=1024?name:null;
    }
    private static CompoundTag typedPackedRow(ChunkNbtDocument doc,Tag candidate){
        if(!(candidate instanceof CompoundTag row))return null;
        var f=row.children();
        if(!(f.get("id") instanceof StringTag id)||
                !FULL_LOADED_PACKED.contains(id.value())&&!namedStockContainer(id.value(),f)||
                !new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))||
                doc.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isEmpty()||
                !(f.get("keepPacked") instanceof ByteTag packed)||packed.value()==0||
                f.containsKey("components")&&!(f.get("components") instanceof CompoundTag c&&c.children().isEmpty()))return null;
        var pos=position(row);if(pos==null||!pos.chunk().equals(doc.position()))return null;
        boolean heat=HEAT_STATIONS.contains(id.value()),brew=BREWING.equals(id.value());
        var timers=heat?HEAT_FIELDS:brew?BREW_FIELDS:id.value().equals("minecraft:hopper")?List.of("TransferCooldown"):List.<String>of();
        String signal=savedSignalField(id.value());
        boolean pot=POT.equals(id.value()),sensor=SENSOR.equals(id.value())||CALIBRATED.equals(id.value());
        boolean lectern=LECTERN.equals(id.value()),banner=BANNER.equals(id.value());
        boolean daylight="minecraft:daylight_detector".equals(id.value()),catalyst="minecraft:sculk_catalyst".equals(id.value());
        boolean sign=SIGN.equals(id.value())||HANGING_SIGN.equals(id.value());
        if((COMPARATOR.equals(id.value())||pot||sensor||lectern||banner||daylight||catalyst||sign)&&f.containsKey("Items"))return null;
        // Only already waxed passive text in this lane. Never promote an
        // unwaxed sign or a row carrying any operator-feature field.
        if(sign&&!f.containsKey("is_waxed"))return null;
        for(var key:f.keySet()){
            if(TYPED_META.contains(key))continue;
            if(timers.contains(key)||key.equals(signal)){
                var number=ChunkSidecarNbt.number(f.get(key));
                if(number==null||!Double.isFinite(number.doubleValue()))return null;
            }else if((heat||brew)&&SPEED.equals(key)){
                var number=ChunkSidecarNbt.number(f.get(key));
                if(number==null||!Float.isFinite(number.floatValue()))return null;
            }else if(heat&&RECIPES.equals(key)){
                if(!(f.get(key) instanceof CompoundTag recipes))return null;
                for(var value:recipes.children().values()){
                    var number=ChunkSidecarNbt.number(value);
                    if(number==null||!Double.isFinite(number.doubleValue()))return null;
                }
            }else if(id.value().equals("minecraft:campfire")&&(key.equals("CookingTimes")||key.equals("CookingTotalTimes"))){
                if(!(f.get(key) instanceof IntArrayTag))return null;
            }else if(pot&&key.equals("item")){
                if(!(f.get(key) instanceof CompoundTag stack)||!PLAIN_ITEM.containsAll(stack.children().keySet())||
                        !(stack.children().get("id") instanceof StringTag))return null;
                if(stack.children().containsKey("count")){
                    var number=ChunkSidecarNbt.number(stack.children().get("count"));
                    if(number==null||!Double.isFinite(number.doubleValue()))return null;
                }
            }else if(pot&&key.equals("sherds")){
                if(!allPlainSherds(f.get(key),false))return null;
            }else if(lectern&&key.equals("Book")){
                if(!canonicalWritableBook(f.get(key)))return null;
            }else if(namedStockContainer(id.value(),f)&&key.equals("CustomName")){
                if(literalName(f.get(key))==null)return null;
            }else if(sign&&SIGN_FIELDS.contains(key)){
                if(key.equals("is_waxed")){
                    var wax=ChunkSidecarNbt.number(f.get(key));
                    if(wax==null||!Double.isFinite(wax.doubleValue()))return null;
                }else if(!plainSignSide(f.get(key),false))return null;
            }else if(catalyst&&key.equals("cursors")){
                if(!plainCatalystCursors(f.get(key)))return null;
            }else if(banner&&(key.equals("CustomName")||key.equals("patterns"))){
                // Full stock named-holder/literal validation at actual resolve.
            }else if(sensor&&key.equals("listener")){
                // A canonical in-flight source-less ordinary block event can
                // use the already supported saved sensor countdown. Nothing
                // else may enter the separate idle path.
                if(plainCarriedSensor(f.get(key),pos.x(),pos.y(),pos.z(),CALIBRATED.equals(id.value())?16:8))continue;
                if(!(f.get(key) instanceof CompoundTag listener)||!IDLE_LISTENER_FIELDS.containsAll(listener.children().keySet())||
                        !(listener.children().get("selector") instanceof CompoundTag selector)||
                        !IDLE_SELECTOR_FIELDS.equals(selector.children().keySet()))return null;
                var tick=ChunkSidecarNbt.number(selector.children().get("tick"));
                if(tick==null||!Double.isFinite(tick.doubleValue()))return null;
                if(listener.children().containsKey("event_delay")){
                    var delay=ChunkSidecarNbt.number(listener.children().get("event_delay"));
                    if(delay==null||!Double.isFinite(delay.doubleValue())||delay.intValue()!=0)return null;
                }
            }else return null;
        }
        if(f.containsKey("Items")){
            if(!(f.get("Items") instanceof ListTag list)||list.elements().size()>4096||
                    !list.elements().isEmpty()&&list.elementType()!=10)return null;
            for(var item:list.elements()){
                if(!(item instanceof CompoundTag stack)||!STACK.containsAll(stack.children().keySet()))return null;
                var slot=ChunkSidecarNbt.number(stack.children().get("Slot"));
                var count=ChunkSidecarNbt.number(stack.children().get("count"));
                if(slot!=null&&!Double.isFinite(slot.doubleValue())||count!=null&&!Double.isFinite(count.doubleValue()))return null;
            }
        }
        return row;
    }

    /** Already decoded source-less stock block event with no selected
     * candidate/UUID source or implicit payload changes. Match the existing
     * saved sensor's exact geometric distance, radius and carried timer. */
    private static boolean plainCarriedSensor(Tag raw,int x,int y,int z,int radius){
        if(!(raw instanceof CompoundTag listener)||!listener.children().keySet().equals(Set.of("event","selector","event_delay")))return false;
        var f=listener.children();
        if(!new CompoundTag(Map.of("tick",new LongTag(-1))).equals(f.get("selector"))||
                !(f.get("event_delay") instanceof IntTag delay)||delay.value()<1||
                !(f.get("event") instanceof CompoundTag event)||!event.children().keySet().equals(Set.of("game_event","distance","pos")))return false;
        var data=event.children();
        if(!(data.get("game_event") instanceof StringTag kind)||
                !kind.value().equals("minecraft:block_change")&&!kind.value().equals("minecraft:block_destroy")||
                !(data.get("distance") instanceof FloatTag distance)||!Float.isFinite(distance.value())||
                distance.value()<1||distance.value()>radius||delay.value()>(int)distance.value()||
                !(data.get("pos") instanceof ListTag coordinates)||coordinates.elementType()!=6||coordinates.elements().size()!=3)return false;
        double[] center={x+.5,y+.5,z+.5};double squared=0;
        for(int i=0;i<3;i++){
            if(!(coordinates.elements().get(i) instanceof DoubleTag axis)||!Double.isFinite(axis.value()))return false;
            double delta=axis.value()-center[i];squared+=delta*delta;
        }
        return (float)Math.sqrt(squared)==distance.value();
    }

    private static final Set<String> CURSOR_FIELDS=Set.of("pos","charge","update_delay","decay_delay","facings");
    private static final Set<String> CURSOR_FACES=Set.of("down","up","north","south","west","east");
    private static boolean plainCatalystCursors(Tag value){
        if(!(value instanceof ListTag list)||list.elements().size()>32||!list.elements().isEmpty()&&list.elementType()!=10)return false;
        for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag cursor)||!CURSOR_FIELDS.containsAll(cursor.children().keySet())||
                    !(cursor.children().get("pos") instanceof IntArrayTag pos)||pos.value().length!=3)return false;
            var f=cursor.children();
            for(var key:List.of("charge","update_delay","decay_delay"))if(f.containsKey(key)){
                var number=ChunkSidecarNbt.number(f.get(key));
                if(number==null||!Double.isFinite(number.doubleValue()))return false;
            }
            if(f.containsKey("facings")){
                if(!(f.get("facings") instanceof ListTag faces)||faces.elements().size()>32||!faces.elements().isEmpty()&&faces.elementType()!=8)return false;
                for(var face:faces.elements())if(!(face instanceof StringTag name)||!CURSOR_FACES.contains(name.value()))return false;
            }
        }
        return true;
    }

    /** Only the existing no-spread saved delayed/expired/far owner is
     * admitted here. An active near cursor or any undecoded field remains
     * waiting, without turning this load into a new spread implementation. */
    private static Map<String,Tag> readPackedCatalystFields(Map<String,Tag> fields,int x,int y,int z){
        var out=BlockEntitySaveOracle.readPendingCatalyst(fields);
        if(out==null||!(out.get("cursors") instanceof ListTag list)||
                !plainCatalystCursors(list)||fields.get("cursors") instanceof ListTag old&&old.elements().size()!=list.elements().size())return null;
        for(var raw:list.elements()){
            var f=((CompoundTag)raw).children();int[] pos=((IntArrayTag)f.get("pos")).value();
            int charge=f.get("charge") instanceof IntTag c?c.value():0;
            int delay=f.get("update_delay") instanceof IntTag d?d.value():0;
            boolean far=Math.abs((long)pos[0]-x)>1024||Math.abs((long)pos[1]-y)>1024||Math.abs((long)pos[2]-z)>1024;
            if(!far){
                var p=new calcite.game.BlockPos(pos[0],pos[1],pos[2]);
                if(!calcite.game.BlockPos.unpack(p.pack()).equals(p)||charge>0&&delay==0)return null;
            }
        }
        return out;
    }

    /** This bounded packed owner only admits a plain canonical writable book
     * (already saved, no signed or written book or dynamic/rich components). The
     * actual loaded codec must also round-trip the entire Book unchanged. */
    private static boolean canonicalWritableBook(Tag value){
        if(!(value instanceof CompoundTag book))return false;
        var f=book.children();
        if(!Set.of("id","count","components").containsAll(f.keySet())||
                !new StringTag("minecraft:writable_book").equals(f.get("id"))||
                !new IntTag(1).equals(f.get("count")))return false;
        if(!f.containsKey("components"))return true;
        if(!(f.get("components") instanceof CompoundTag patch)||patch.children().size()!=1||
                !(patch.children().get("minecraft:writable_book_content") instanceof CompoundTag content)||
                !content.children().keySet().equals(Set.of("pages"))||
                !(content.children().get("pages") instanceof ListTag pages)||pages.elements().size()>100)return false;
        for(var page:pages.elements()){
            if(!(page instanceof CompoundTag plain)||!plain.children().keySet().equals(Set.of("raw"))||
                    !(plain.children().get("raw") instanceof StringTag))return false;
        }
        return true;
    }

    /** The current FULL pending DUMMY is a fresh block entity of its real
     * block, not a load of missing NBT. Keep the limited proto
     * completion separate from the typed-loaded path. */
    private static String freshPendingType(ChunkNbtDocument doc,int state){
        if(state<0||state>=ChunkProperties.vanilla26_4_1().stateCount())return null;
        String existing=type(state);
        if(existing!=null)return existing;
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))||
                doc.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isEmpty()||
                !BlockEntityStates.hasBlockEntity(state))return null;
        String fresh=StockTemplateBlockEntities.typeForStockBlock(VanillaWorldRegistries.v26_4_1().blockType(state));
        return fresh!=null&&FRESH_FULL.contains(fresh)?fresh:null;
    }

    /** The typed loaded owner derives its kind from the actual held block,
     * independently of the limited fresh constructor and proto set.
     * typedPackedRow has already established the current FULL format. */
    private static String loadedPendingType(int state){
        if(state<0||state>=ChunkProperties.vanilla26_4_1().stateCount()||!BlockEntityStates.hasBlockEntity(state))return null;
        return StockTemplateBlockEntities.typeForStockBlock(VanillaWorldRegistries.v26_4_1().blockType(state));
    }

    private static Optional<CompoundTag> resolve(ChunkNbtDocument doc,WorldChunk body,CompoundTag row){
        var f=row.children();int x=((IntTag)f.get("x")).value(),y=((IntTag)f.get("y")).value(),z=((IntTag)f.get("z")).value();
        if(y<body.minY()||y>=body.maxYExclusive())return Optional.empty();
        return resolveAtState(doc,row,body.block(x&15,y,z&15));
    }

    private static Optional<CompoundTag> resolveAtState(ChunkNbtDocument doc,CompoundTag row,int state){
        var f=row.children();int x=((IntTag)f.get("x")).value(),y=((IntTag)f.get("y")).value(),z=((IntTag)f.get("z")).value();
        String id=((StringTag)f.get("id")).value();
        boolean namedContainer=namedStockContainer(id,f);
        boolean loaded=FULL_LOADED_PACKED.contains(id)||namedContainer;
        String type=loaded?loadedPendingType(state):id.equals("DUMMY")?freshPendingType(doc,state):type(state);
        if(type==null)return Optional.empty();
        Map<String,Tag> out;
        if(loaded){
            if(!id.equals(type))return Optional.empty();
            // Only fully decoded families can leave this packed state;
            // malformed or unsupported rows retain their exact before-image.
            try{
                if(type.equals("minecraft:daylight_detector"))out=new HashMap<>(); // native loaded has no additional fields
                else if(type.equals("minecraft:sculk_catalyst"))out=readPackedCatalystFields(f,x,y,z);
                else if(type.equals(SIGN)||type.equals(HANGING_SIGN)){
                    out=BlockEntitySaveOracle.readPendingSignText(f);
                    if(out==null||!new ByteTag((byte)1).equals(out.get("is_waxed"))||
                            !plainSignSide(out.get("front_text"),true)||!plainSignSide(out.get("back_text"),true))return Optional.empty();
                }else if(type.equals(BANNER)){
                    out=readPackedBannerFields(f);
                }else if(type.equals(LECTERN)){
                    var book=f.get("Book");
                    boolean hasBook=VanillaWorldRegistries.v26_4_1().commandText(state).contains("has_book=true");
                    if(hasBook!=(book!=null))return Optional.empty();
                    out=BlockEntitySaveOracle.readPendingLectern(f);
                    if(out==null||!Objects.equals(book,out.get("Book"))||
                            (book!=null?!(out.get("Page") instanceof IntTag):out.containsKey("Page")))return Optional.empty();
                }else if(type.equals(SENSOR)||type.equals(CALIBRATED)){
                    out=BlockEntitySaveOracle.readPendingSensor(f);
                    if(out==null||!(out.get("last_vibration_frequency") instanceof IntTag)||
                            !(out.get("listener") instanceof CompoundTag listener))return Optional.empty();
                    boolean idle=listener.children().equals(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
                    boolean carried=plainCarriedSensor(f.get("listener"),x,y,z,CALIBRATED.equals(type)?16:8);
                    if(carried?!listener.equals(f.get("listener")):!idle)return Optional.empty();
                }else out=BlockEntitySaveOracle.readPendingContainer(type,f);
                if(namedContainer&&(out==null||!Objects.equals(literalName(f.get("CustomName")),out.get("CustomName"))))
                    return Optional.empty();
            }catch(IllegalArgumentException|UnsupportedOperationException unsupported){return Optional.empty();}
        }else out=ownFields(type,row);
        if(out==null)return Optional.empty();
        out.put("components",new CompoundTag(Map.of()));out.put("id",new StringTag(type));
        out.put("x",f.get("x"));out.put("y",f.get("y"));out.put("z",f.get("z"));out.put("keepPacked",new ByteTag((byte)0));
        return Optional.of(new CompoundTag(out));
    }

    private static Map<String,Tag> ownFields(String type,CompoundTag row){
        var f=row.children();
        var id=((StringTag)f.get("id")).value();
        if(!id.equals("DUMMY")){
            if(!type.equals(id))return null;
            return BlockEntitySaveOracle.readPendingContainer(type,f);
        }
        var out=new HashMap<String,Tag>();
        switch(type){
            case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:dispenser","minecraft:dropper"
                    -> out.put("Items",new ListTag(0,List.of()));
            case "minecraft:comparator" -> out.put("OutputSignal",new IntTag(0));
            case "minecraft:hopper" -> {
                out.put("Items",new ListTag(0,List.of()));out.put("TransferCooldown",new IntTag(-1));
            }
            case "minecraft:shulker_box" -> { /* Fresh empty shulker omits Items. */ }
            case "minecraft:furnace","minecraft:blast_furnace","minecraft:smoker" -> {
                out.put("Items",new ListTag(0,List.of()));
                for(String key:List.of("cooking_time_spent","cooking_total_time","lit_time_remaining","lit_total_time"))
                    out.put(key,new IntTag(0));
                out.put("speed_multiplier",new FloatTag(1));out.put("RecipesUsed",new CompoundTag(Map.of()));
            }
            case "minecraft:brewing_stand" -> {
                out.put("Items",new ListTag(0,List.of()));
                // A fresh stand's own totals are zero; 400 and 20 are the
                // different native loadAdditional defaults for a saved row.
                for(String key:List.of("BrewTime","total_brew_time","Fuel","total_fuel"))out.put(key,new IntTag(0));
                out.put("speed_multiplier",new FloatTag(1));
            }
            case "minecraft:campfire" -> {
                out.put("Items",new ListTag(0,List.of()));
                out.put("CookingTimes",new IntArrayTag(new int[4]));
                out.put("CookingTotalTimes",new IntArrayTag(new int[4]));
            }
            case "minecraft:chiseled_bookshelf" -> {
                out.put("Items",new ListTag(0,List.of()));out.put("last_interacted_slot",new IntTag(-1));
            }
            case "minecraft:shelf" -> {
                out.put("Items",new ListTag(0,List.of()));out.put("align_items_to_bottom",new ByteTag((byte)0));
            }
            case "minecraft:lectern","minecraft:decorated_pot","minecraft:daylight_detector" -> { /* Native empty fresh additional data. */ }
            case "minecraft:sculk_catalyst" -> out.put("cursors",new ListTag(0,List.of()));
            case "minecraft:sculk_sensor","minecraft:calibrated_sculk_sensor" -> {
                out.put("last_vibration_frequency",new IntTag(0));
                out.put("listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0))));
            }
        }
        return out;
    }

    private static BlockPos position(Tag tag){
        if(tag instanceof CompoundTag c&&c.children().get("x") instanceof IntTag x
                &&c.children().get("y") instanceof IntTag y&&c.children().get("z") instanceof IntTag z)
            return new BlockPos(x.value(),y.value(),z.value());
        return null;
    }

    private static Tag activeContainer(WorldChunk body,CompoundTag row){
        var f=row.children();String id=((StringTag)f.get("id")).value();
        if(!CONTAINERS.contains(id)||f.get("keepPacked") instanceof ByteTag packed&&packed.value()!=0
                ||f.containsKey("LootTable")||!(f.get("Items") instanceof ListTag items))return row;
        var pos=position(row);
        if(pos.y()<body.minY()||pos.y()>=body.maxYExclusive()
                ||!id.equals(type(body.block(pos.x()&15,pos.y(),pos.z()&15))))return row;
        // Canonical plain rows need no codec allocation on the common load path.
        int capacity=id.equals("minecraft:dispenser")||id.equals("minecraft:dropper")?9:27;
        if(canonicalSlots(items,capacity))return row;
        // The saved slotted-item codec keeps the last item at each valid slot, in slot order.
        var own=BlockEntitySaveOracle.readPendingContainer(id,f);
        if(own==null||Objects.equals(items,own.get("Items")))return row;
        var normalized=new LinkedHashMap<>(f);
        for(String key:List.of("Items","LootTable","LootTableSeed"))normalized.remove(key);
        normalized.putAll(own);
        normalized.put("components",new CompoundTag(Map.of()));
        return new CompoundTag(normalized);
    }

    private static final String COMPARATOR="minecraft:comparator",BOOKSHELF="minecraft:chiseled_bookshelf",SHELF="minecraft:shelf",
            LECTERN="minecraft:lectern",SENSOR="minecraft:sculk_sensor",CALIBRATED="minecraft:calibrated_sculk_sensor",
            POT="minecraft:decorated_pot",SIGN="minecraft:sign",HANGING_SIGN="minecraft:hanging_sign",BANNER="minecraft:banner";
    private static String savedSignalField(String id){
        return switch(id){
            case COMPARATOR -> "OutputSignal";
            case BOOKSHELF -> "last_interacted_slot";
            case SHELF -> "align_items_to_bottom";
            case LECTERN -> "Page";
            case SENSOR,CALIBRATED -> "last_vibration_frequency";
            default -> null;
        };
    }

    /** Existing active stock container/signal rows are not pending container markers.
     * Leave unsupported loot/locked/custom item rows, malformed field types
     * and all packed rows to their existing ownership paths. */
    private static CompoundTag activePlainRow(ChunkNbtDocument doc,Tag candidate){
        if(!(candidate instanceof CompoundTag row))return null;
        var fields=row.children();
        if(!(fields.get("id") instanceof StringTag id)||
                !(id.value().equals("minecraft:hopper")||id.value().equals("minecraft:shulker_box")
                        ||id.value().equals("minecraft:campfire")||id.value().equals(POT)||id.value().equals(SIGN)||
                        id.value().equals(HANGING_SIGN)||id.value().equals(BANNER)||savedSignalField(id.value())!=null)||
                !new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))||
                doc.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isEmpty()||
                fields.containsKey("LootTable")||fields.containsKey("LootTableSeed")||
                fields.containsKey("lock")||fields.containsKey("Lock")||fields.containsKey("CustomName")&&!id.value().equals(BANNER)||
                fields.containsKey("components")&&!(fields.get("components") instanceof CompoundTag components&&components.children().isEmpty())||
                fields.containsKey("keepPacked")&&!(fields.get("keepPacked") instanceof ByteTag b&&b.value()==0))
            return null;
        var pos=position(row);
        if(pos==null||!pos.chunk().equals(doc.position()))return null;
        var cooldown=fields.get("TransferCooldown");
        if(id.value().equals("minecraft:hopper")&&cooldown!=null){
            var number=ChunkSidecarNbt.number(cooldown);
            if(number==null||!Double.isFinite(number.doubleValue()))return null;
        }
        // The campfire's two primitive arrays are loaded into fixed four-slot
        // storage. Keep malformed tag kinds in their existing unported path.
        if(id.value().equals("minecraft:campfire")&&
                (fields.containsKey("CookingTimes")&&!(fields.get("CookingTimes") instanceof IntArrayTag)||
                 fields.containsKey("CookingTotalTimes")&&!(fields.get("CookingTotalTimes") instanceof IntArrayTag)))return null;
        String signal=savedSignalField(id.value());
        if(signal!=null&&fields.containsKey(signal)){
            var value=ChunkSidecarNbt.number(fields.get(signal));
            if(value==null||!Double.isFinite(value.doubleValue()))return null;
        }
        var items=fields.get("Items");
        if(items!=null){
            if(!(items instanceof ListTag list)||list.elements().size()>4096||
                    !list.elements().isEmpty()&&list.elementType()!=10)return null;
            for(var item:list.elements()){
                if(!(item instanceof CompoundTag stack)||!STACK.containsAll(stack.children().keySet()))return null;
                var slot=ChunkSidecarNbt.number(stack.children().get("Slot"));
                var count=ChunkSidecarNbt.number(stack.children().get("count"));
                if(slot!=null&&!Double.isFinite(slot.doubleValue())||count!=null&&!Double.isFinite(count.doubleValue()))return null;
            }
        }
        return row;
    }

    private static Tag activePlainContainer(WorldChunk body,CompoundTag row){
        var pos=position(row);
        if(pos.y()<body.minY()||pos.y()>=body.maxYExclusive())return row;
        int state=body.block(pos.x()&15,pos.y(),pos.z()&15);
        var registry=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=ChunkProperties.vanilla26_4_1().stateCount()||!BlockEntityStates.hasBlockEntity(state))
            return row;
        var fields=row.children();String id=((StringTag)fields.get("id")).value();
        boolean hopper=id.equals("minecraft:hopper"),campfire=id.equals("minecraft:campfire");
        if(hopper?registry.blockType(state)!=registry.blockTypeId(id):
                !id.equals(StockTemplateBlockEntities.typeForStockBlock(registry.blockType(state))))return row;
        String signal=savedSignalField(id);
        if(id.equals(POT))return activePot(row);
        if(id.equals(SIGN)||id.equals(HANGING_SIGN))return activeSignText(row);
        if(id.equals(BANNER))return activeBanner(row);
        if(id.equals(LECTERN))return activeLecternPage(row,registry.commandText(state).contains("has_book=true"));
        if(id.equals(SENSOR)||id.equals(CALIBRATED))return activeIdleSensor(row);
        if(signal!=null)return activeSignalContainer(row,id,signal);
        var oldItems=fields.get("Items");var oldCooldown=fields.get("TransferCooldown");
        if(hopper){
            if(oldCooldown instanceof IntTag&&oldItems instanceof ListTag list&&
                    (list.elements().isEmpty()?list.elementType()==0:canonicalSlots(list,5)))return row;
        }else if(campfire){
            if(oldItems instanceof ListTag list&&(list.elements().isEmpty()?list.elementType()==0:canonicalSlots(list,4))&&
                    fourInts(fields.get("CookingTimes"))&&fourInts(fields.get("CookingTotalTimes")))return row;
        }else if(oldItems==null||oldItems instanceof ListTag list&&!list.elements().isEmpty()&&canonicalSlots(list,27)){
            return row;
        }
        // Share the loaded container codec for slotted ItemStackWithSlot/
        // ContainerHelper, including the hopper's NumericTag.intValue and
        // the shulker's saveAllItems(..., false) empty-field omission and
        // the campfire's fixed-length cooking arrays.
        var input=new HashMap<String,Tag>();
        if(oldItems!=null)input.put("Items",oldItems);
        if(hopper&&oldCooldown!=null)input.put("TransferCooldown",oldCooldown);
        if(campfire)for(String field:List.of("CookingTimes","CookingTotalTimes"))
            if(fields.containsKey(field))input.put(field,fields.get(field));
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingContainer(id,input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null)return row;
        var items=loaded.get("Items");var cooldown=loaded.get("TransferCooldown");
        if(items!=null&&!(items instanceof ListTag)||
                hopper&&(!(items instanceof ListTag)||!(cooldown instanceof IntTag))||
                campfire&&(!(items instanceof ListTag)||!fourInts(loaded.get("CookingTimes"))||
                        !fourInts(loaded.get("CookingTotalTimes"))))return row;
        if(Objects.equals(oldItems,items)&&(!hopper||Objects.equals(oldCooldown,cooldown))&&
                (!campfire||Objects.equals(fields.get("CookingTimes"),loaded.get("CookingTimes"))&&
                        Objects.equals(fields.get("CookingTotalTimes"),loaded.get("CookingTotalTimes"))))return row;
        var canonical=new LinkedHashMap<>(fields);
        if(items==null)canonical.remove("Items");else canonical.put("Items",items);
        if(hopper)canonical.put("TransferCooldown",cooldown);
        if(campfire)for(String field:List.of("CookingTimes","CookingTotalTimes"))canonical.put(field,loaded.get(field));
        return new CompoundTag(canonical);
    }

    private static final List<String> SIGN_FIELDS=List.of("front_text","back_text","is_waxed");
    private static final Set<String> SIGN_SIDE=Set.of("messages","filtered_messages","color","has_glowing_text"),LITERAL=Set.of("text");

    private static boolean plainSignLines(Tag value,boolean canonical){
        if(!(value instanceof ListTag lines)||lines.elements().size()!=4||canonical&&lines.elementType()!=8)return false;
        for(Tag raw:lines.elements()){
            if(!canonical&&raw instanceof CompoundTag c&&LITERAL.equals(c.children().keySet()))raw=c.children().get("text");
            if(!(raw instanceof StringTag text)||text.value().length()>1024)return false;
        }
        return true;
    }

    private static boolean flagByte(Tag value){
        return value instanceof ByteTag b&&(b.value()==0||b.value()==1);
    }

    private static boolean plainSignSide(Tag value,boolean canonical){
        if(value==null)return !canonical;
        if(!(value instanceof CompoundTag side)||!SIGN_SIDE.containsAll(side.children().keySet())||
                !plainSignLines(side.children().get("messages"),canonical))return false;
        var fields=side.children();
        if(fields.containsKey("filtered_messages")&&
                (!plainSignLines(fields.get("filtered_messages"),canonical)||canonical&&Objects.equals(fields.get("messages"),fields.get("filtered_messages"))))
            return false;
        if(canonical)return fields.get("color") instanceof StringTag&&flagByte(fields.get("has_glowing_text"));
        if(fields.containsKey("color")&&!(fields.get("color") instanceof StringTag))return false;
        if(fields.containsKey("has_glowing_text")){
            var glow=ChunkSidecarNbt.number(fields.get("has_glowing_text"));
            if(glow==null||!Double.isFinite(glow.doubleValue()))return false;
        }
        return true;
    }

    /** Only the existing stock public literal text, dye and native numeric
     * cosmetic flags. Refuse any operator-feature, rich/dynamic component or
     * unfamiliar side field; there is no sign edit or command execution. */
    /** An ordinary canonical passive sign has no other live owner or retained payload. */
    static boolean plainPassiveSign(CompoundTag row){
        var fields=row.children();
        return Set.of("id","x","y","z","front_text","back_text","is_waxed").equals(fields.keySet())
                &&flagByte(fields.get("is_waxed"))&&plainSignSide(fields.get("front_text"),true)&&plainSignSide(fields.get("back_text"),true);
    }
    private static Tag activeSignText(CompoundTag row){
        var fields=row.children();
        if(fields.containsKey("allow_op_features")||fields.containsKey("Items")||fields.containsKey("Book")||
                !plainSignSide(fields.get("front_text"),false)||!plainSignSide(fields.get("back_text"),false))return row;
        if(fields.containsKey("is_waxed")){
            var wax=ChunkSidecarNbt.number(fields.get("is_waxed"));
            if(wax==null||!Double.isFinite(wax.doubleValue()))return row;
        }
        if(flagByte(fields.get("is_waxed"))&&plainSignSide(fields.get("front_text"),true)&&plainSignSide(fields.get("back_text"),true))
            return row;
        var input=new HashMap<String,Tag>();
        for(String key:SIGN_FIELDS)if(fields.containsKey(key))input.put(key,fields.get(key));
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingSignText(input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||!flagByte(loaded.get("is_waxed"))||
                !plainSignSide(loaded.get("front_text"),true)||!plainSignSide(loaded.get("back_text"),true))return row;
        var out=new LinkedHashMap<>(fields);
        for(String key:List.of("front_text","back_text")){
            var next=(CompoundTag)loaded.get(key);
            var ordered=new LinkedHashMap<String,Tag>();
            if(fields.get(key) instanceof CompoundTag old)for(String field:old.children().keySet())
                if(next.children().containsKey(field))ordered.put(field,next.children().get(field));
            for(String field:List.of("messages","filtered_messages","color","has_glowing_text"))
                if(next.children().containsKey(field))ordered.putIfAbsent(field,next.children().get(field));
            out.put(key,new CompoundTag(ordered));
        }
        out.put("is_waxed",loaded.get("is_waxed"));
        return out.equals(fields)?row:new CompoundTag(out);
    }

    private static final Set<String> BANNER_LAYER=Set.of("pattern","color");

    /** Typed waiting banner: only complete plain literal/stock pattern
     * fields; every decoded named holder must be available in the existing
     * stock item registry. No inline/custom or partial layer materialization. */
    private static Map<String,Tag> readPackedBannerFields(Map<String,Tag> fields){
        var name=fields.get("CustomName");var patterns=fields.get("patterns");Tag literal=name;
        if(name instanceof CompoundTag c&&LITERAL.equals(c.children().keySet()))literal=c.children().get("text");
        if(name!=null&&(!(literal instanceof StringTag text)||text.value().length()>1024))return null;
        var known=new HashSet<String>();
        if(patterns!=null){
            if(!(patterns instanceof ListTag list)||list.elements().size()>calcite.wire.StockItemOrnaments.LIMIT||
                    !list.elements().isEmpty()&&list.elementType()!=10)return null;
            for(Tag raw:list.elements()){
                if(!(raw instanceof CompoundTag layer)||!BANNER_LAYER.equals(layer.children().keySet())||
                        !(layer.children().get("pattern") instanceof StringTag pattern)||
                        !(layer.children().get("color") instanceof StringTag dye)||
                        calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value())==null)return null;
                var parsed=BlockEntitySaveOracle.parseId(pattern.value());
                var holder=calcite.wire.StockItemOrnaments.Named.parse(calcite.wire.StockItemOrnaments.Registry.BANNER,parsed.id());
                if(holder==null)return null;
                known.add(holder.name());
            }
        }
        var out=BlockEntitySaveOracle.readPendingBanner(fields,known);
        if(out==null||name!=null&&!(out.get("CustomName") instanceof StringTag))return null;
        if(patterns instanceof ListTag list){
            if(list.elements().isEmpty()){
                if(out.containsKey("patterns"))return null;
            }else if(!(out.get("patterns") instanceof ListTag loaded)||loaded.elements().size()!=list.elements().size())return null;
        }
        return out;
    }

    /** Current stock named pattern holders already used by saved-item and
     * packet codecs; admit no custom registry, inline layer, partial value or
     * rich/dynamic custom name. An empty native pattern list is omitted. */
    private static Tag activeBanner(CompoundTag row){
        var fields=row.children();var name=fields.get("CustomName");var patterns=fields.get("patterns");
        if(fields.containsKey("Items")||fields.containsKey("Book"))return row;
        Tag literal=name;
        if(name instanceof CompoundTag c&&LITERAL.equals(c.children().keySet()))literal=c.children().get("text");
        if(name!=null&&(!(literal instanceof StringTag text)||text.value().length()>1024))return row;
        boolean canonical=name==null||name instanceof StringTag;
        if(patterns==null&&canonical)return row;
        Set<String> known=new HashSet<>();
        if(patterns!=null){
            if(!(patterns instanceof ListTag list)||list.elements().size()>calcite.wire.StockItemOrnaments.LIMIT||
                    !list.elements().isEmpty()&&list.elementType()!=10)return row;
            canonical&=!list.elements().isEmpty();
            for(Tag raw:list.elements()){
                if(!(raw instanceof CompoundTag layer)||!BANNER_LAYER.equals(layer.children().keySet())||
                        !(layer.children().get("pattern") instanceof StringTag pattern)||
                        !(layer.children().get("color") instanceof StringTag dye)||
                        calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value())==null)return row;
                var parsed=BlockEntitySaveOracle.parseId(pattern.value());
                var holder=calcite.wire.StockItemOrnaments.Named.parse(calcite.wire.StockItemOrnaments.Registry.BANNER,parsed.id());
                if(holder==null)return row;
                known.add(holder.name());canonical&=holder.name().equals(pattern.value());
            }
        }
        if(canonical)return row;
        var input=new HashMap<String,Tag>();
        if(name!=null)input.put("CustomName",name);
        if(patterns!=null)input.put("patterns",patterns);
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingBanner(input,known);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||name!=null&&!(loaded.get("CustomName") instanceof StringTag)||
                patterns instanceof ListTag list&&!list.elements().isEmpty()&&!(loaded.get("patterns") instanceof ListTag))return row;
        var out=new LinkedHashMap<>(fields);
        if(name!=null)out.put("CustomName",loaded.get("CustomName"));
        if(patterns instanceof ListTag old){
            if(old.elements().isEmpty())out.remove("patterns");
            else if(loaded.get("patterns") instanceof ListTag decoded&&decoded.elements().size()==old.elements().size()){
                var ordered=new ArrayList<Tag>();
                for(int i=0;i<old.elements().size();i++){
                    var prior=(CompoundTag)old.elements().get(i);
                    var layer=(CompoundTag)decoded.elements().get(i);
                    var values=new LinkedHashMap<String,Tag>();
                    for(String key:prior.children().keySet())values.put(key,layer.children().get(key));
                    ordered.add(new CompoundTag(values));
                }
                out.put("patterns",new ListTag(10,ordered));
            }else return row;
        }
        return out.equals(fields)?row:new CompoundTag(out);
    }

    private static final Set<String> POT_SIDES=Set.of("back","left","right","front"),PLAIN_ITEM=Set.of("id","count");
    private static boolean allPlainSherds(Tag raw,boolean canonical){
        if(raw==null)return true;
        if(!(raw instanceof CompoundTag sides))return false;
        if(sides.children().isEmpty())return !canonical; // native saves no empty sherd map
        if(!POT_SIDES.equals(sides.children().keySet()))return false;
        for(var side:sides.children().values()){
            StringTag name;
            if(!canonical&&side instanceof StringTag id)name=id;
            else if(side instanceof CompoundTag stack&&PLAIN_ITEM.containsAll(stack.children().keySet())&&
                    stack.children().get("id") instanceof StringTag id){
                if(stack.children().containsKey("count")){
                    var count=ChunkSidecarNbt.number(stack.children().get("count"));
                    if(canonical||count==null||!Double.isFinite(count.doubleValue())||count.intValue()!=1)return false;
                }
                name=id;
            }else return false;
            var parsed=BlockEntitySaveOracle.parseId(name.value());
            if(parsed.id()==null||canonical&&!name.value().equals(parsed.id())||
                    !calcite.wire.StockItemContents.Pot.stockSherd(parsed.id()))return false;
        }
        return true;
    }

    /** The existing stock pot analog/loot presentation supports one plain
     * stack and four ordinary sherd templates, with no pending loot or absent
     * custom item codecs. Do not turn any unsupported row into an active pot. */
    private static Tag activePot(CompoundTag row){
        var fields=row.children();var item=fields.get("item");var sherds=fields.get("sherds");
        if(fields.containsKey("Items")||!allPlainSherds(sherds,false))return row;
        boolean canonicalItem=true;
        if(item!=null){
            if(!(item instanceof CompoundTag stack)||!PLAIN_ITEM.containsAll(stack.children().keySet())||
                    !(stack.children().get("id") instanceof StringTag name))return row;
            var count=ChunkSidecarNbt.number(stack.children().get("count"));
            if(stack.children().containsKey("count")&&(count==null||!Double.isFinite(count.doubleValue())))return row;
            canonicalItem=name.value().startsWith("minecraft:")&&stack.children().get("count") instanceof IntTag n&&
                    n.value()>=1&&n.value()<=99;
        }
        if(canonicalItem&&allPlainSherds(sherds,true))return row;
        var input=new HashMap<String,Tag>();
        if(item!=null)input.put("item",item);
        if(sherds!=null)input.put("sherds",sherds);
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingContainer(POT,input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        boolean emptySherds=sherds instanceof CompoundTag map&&map.children().isEmpty();
        if(loaded==null||item!=null&&!(loaded.get("item") instanceof CompoundTag)||
                emptySherds&&loaded.get("sherds")!=null||
                sherds!=null&&!emptySherds&&(loaded.get("sherds")==null||!allPlainSherds(loaded.get("sherds"),true)))return row;
        var out=new LinkedHashMap<>(fields);
        if(item!=null)out.put("item",loaded.get("item"));
        if(emptySherds)out.remove("sherds");
        else if(sherds instanceof CompoundTag old&&loaded.get("sherds") instanceof CompoundTag decoded){
            var ordered=new LinkedHashMap<String,Tag>();
            for(String side:old.children().keySet())ordered.put(side,decoded.children().get(side));
            out.put("sherds",new CompoundTag(ordered));
        }
        return out.equals(fields)?row:new CompoundTag(out);
    }

    /** A loaded canonical book determines the lectern's page bounds. Do not
     * rewrite opaque/noncanonical books or infer book placement from metadata. */
    private static Tag activeLecternPage(CompoundTag row,boolean hasBook){
        var fields=row.children();var book=fields.get("Book");var page=fields.get("Page");
        if(hasBook!=(book!=null))return row;
        if(book!=null){
            if(!(book instanceof CompoundTag stack)||
                    !(stack.children().get("id") instanceof StringTag id)||
                    !(id.value().equals("minecraft:writable_book")||id.value().equals("minecraft:written_book")))return row;
            // A page already in bounds cannot change: canonical books have
            // this same count and noncanonical ones are deliberately refused.
            // Avoid decoding every saved page again on the common FULL path.
            if(page instanceof IntTag index&&index.value()>=0&&index.value()<=Math.max(0,BlockSavedMedia.pageCount(stack)-1))
                return row;
        }else if(page==null)return row;
        var input=new HashMap<String,Tag>();
        if(book!=null)input.put("Book",book);
        if(page!=null)input.put("Page",page);
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingLectern(input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||!Objects.equals(book,loaded.get("Book")))return row;
        var canonical=loaded.get("Page");
        if(book!=null&&!(canonical instanceof IntTag)||Objects.equals(page,canonical))return row;
        var out=new LinkedHashMap<>(fields);
        if(canonical==null)out.remove("Page");else out.put("Page",canonical);
        return new CompoundTag(out);
    }

    private static final Set<String> IDLE_LISTENER_FIELDS=Set.of("selector","event_delay"),IDLE_SELECTOR_FIELDS=Set.of("tick");
    /** Only the native idle listener has no event or selected candidate.
     * Normalize its finite zero-delay fields before the existing sensor owner;
     * do not rewrite, drop, promote or execute any carried/selected event. */
    private static Tag activeIdleSensor(CompoundTag row){
        var fields=row.children();String key="last_vibration_frequency";
        var frequency=fields.get(key);var listener=fields.get("listener");
        CompoundTag idle=null;
        if(listener!=null){
            if(!(listener instanceof CompoundTag c)||!IDLE_LISTENER_FIELDS.containsAll(c.children().keySet())||
                    !(c.children().get("selector") instanceof CompoundTag selector)||
                    !IDLE_SELECTOR_FIELDS.equals(selector.children().keySet()))return row;
            var tick=ChunkSidecarNbt.number(selector.children().get("tick"));
            if(tick==null||!Double.isFinite(tick.doubleValue()))return row;
            if(c.children().containsKey("event_delay")){
                var delay=ChunkSidecarNbt.number(c.children().get("event_delay"));
                if(delay==null||!Double.isFinite(delay.doubleValue())||delay.intValue()!=0)return row;
            }
            idle=c;
            if(frequency instanceof IntTag&&selector.children().get("tick").equals(new LongTag(-1))&&
                    new IntTag(0).equals(c.children().get("event_delay")))return row;
        }
        var input=new HashMap<String,Tag>();
        if(frequency!=null)input.put(key,frequency);
        if(listener!=null)input.put("listener",listener);
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingSensor(input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||!(loaded.get(key) instanceof IntTag canonical)||
                !(loaded.get("listener") instanceof CompoundTag next)||
                !(next.children().get("selector") instanceof CompoundTag selector)||
                !selector.children().equals(Map.of("tick",new LongTag(-1)))||
                !new IntTag(0).equals(next.children().get("event_delay"))||
                next.children().size()!=2)return row;
        var out=new LinkedHashMap<>(fields);out.put(key,canonical);
        if(idle!=null){
            var ordered=new LinkedHashMap<String,Tag>();
            for(String old:idle.children().keySet())ordered.put(old,next.children().get(old));
            next.children().forEach(ordered::putIfAbsent);
            next=new CompoundTag(ordered);
        }
        out.put("listener",next);
        return out.equals(fields)?row:new CompoundTag(out);
    }

    /** A matching stock comparator has a scalar output; bookshelves expose the
     * last-interacted slot to redstone, and shelves also expose their slotted
     * Items and alignment in the already existing public update tag. */
    private static Tag activeSignalContainer(CompoundTag row,String id,String key){
        var fields=row.children();var prior=fields.get(key);
        if(id.equals(COMPARATOR)){
            if(prior instanceof IntTag)return row;
            var value=ChunkSidecarNbt.number(prior);
            int signal=value==null?0:value instanceof Float||value instanceof Double?(int)Math.floor(value.doubleValue()):value.intValue();
            var out=new LinkedHashMap<>(fields);out.put(key,new IntTag(signal));return new CompoundTag(out);
        }
        boolean shelf=id.equals(SHELF);
        var oldItems=fields.get("Items");
        if(oldItems instanceof ListTag list&&(list.elements().isEmpty()?list.elementType()==0:canonicalSlots(list,shelf?3:6))&&
                (shelf?prior instanceof ByteTag b&&(b.value()==0||b.value()==1):prior instanceof IntTag))return row;
        var input=new HashMap<String,Tag>();
        if(oldItems!=null)input.put("Items",oldItems);
        if(prior!=null)input.put(key,prior);
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingContainer(id,input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||!(loaded.get("Items") instanceof ListTag)||
                (shelf?!(loaded.get(key) instanceof ByteTag):!(loaded.get(key) instanceof IntTag)))return row;
        if(Objects.equals(oldItems,loaded.get("Items"))&&Objects.equals(prior,loaded.get(key)))return row;
        var out=new LinkedHashMap<>(fields);out.put("Items",loaded.get("Items"));out.put(key,loaded.get(key));
        return new CompoundTag(out);
    }

    private static boolean fourInts(Tag field){
        return field instanceof IntArrayTag a&&a.value().length==4;
    }

    private static boolean canonicalSlots(ListTag items,int capacity){
        int previous=-1;
        for(var entry:items.elements()){
            var stack=((CompoundTag)entry).children();
            if(!(stack.get("Slot") instanceof ByteTag slot)||!(stack.get("id") instanceof StringTag id)
                    ||!id.value().startsWith("minecraft:")||!(stack.get("count") instanceof IntTag count)
                    ||count.value()<1||count.value()>99)return false;
            int index=Byte.toUnsignedInt(slot.value());
            if(index<=previous||index>=capacity)return false;
            previous=index;
        }
        return true;
    }

    private static final Set<String> HEAT_STATIONS=Set.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker");
    private static final String BREWING="minecraft:brewing_stand",SPEED="speed_multiplier",RECIPES="RecipesUsed";
    private static final List<String> HEAT_FIELDS=List.of("cooking_time_spent","cooking_total_time","lit_time_remaining","lit_total_time");
    private static final List<String> BREW_FIELDS=List.of("BrewTime","total_brew_time","Fuel","total_fuel");

    /** Existing stock station metadata is resolved before its menu/tick owner sees it.
     * Only complete plain slotted-item and finite numeric codecs are supported here;
     * no partial recipe maps, loot, lock, custom items or packed rows are materialized. */
    private static CompoundTag stationRow(ChunkNbtDocument doc,Tag candidate){
        if(!(candidate instanceof CompoundTag row))return null;
        var fields=row.children();
        if(!(fields.get("id") instanceof StringTag id)||!HEAT_STATIONS.contains(id.value())&&!BREWING.equals(id.value())||
                !new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))||
                doc.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isEmpty()||
                fields.containsKey("LootTable")||fields.containsKey("LootTableSeed")||
                fields.containsKey("lock")||fields.containsKey("Lock")||fields.containsKey("CustomName")||
                fields.containsKey("components")&&!(fields.get("components") instanceof CompoundTag components&&components.children().isEmpty())||
                fields.containsKey("keepPacked")&&!(fields.get("keepPacked") instanceof ByteTag b&&b.value()==0))return null;
        var pos=position(row);if(pos==null||!pos.chunk().equals(doc.position()))return null;
        boolean heat=HEAT_STATIONS.contains(id.value());
        for(String key:heat?HEAT_FIELDS:BREW_FIELDS)if(fields.containsKey(key)){
            var value=ChunkSidecarNbt.number(fields.get(key));
            if(value==null||!Double.isFinite(value.doubleValue()))return null;
        }
        if(fields.containsKey(SPEED)){
            var value=ChunkSidecarNbt.number(fields.get(SPEED));
            if(value==null||!Float.isFinite(value.floatValue()))return null;
        }
        if(heat&&fields.containsKey(RECIPES)){
            if(!(fields.get(RECIPES) instanceof CompoundTag recipes))return null;
            for(var value:recipes.children().values()){
                var number=ChunkSidecarNbt.number(value);
                if(number==null||!Double.isFinite(number.doubleValue()))return null;
            }
        }
        var items=fields.get("Items");
        if(items!=null){
            if(!(items instanceof ListTag list)||list.elements().size()>4096||
                    !list.elements().isEmpty()&&list.elementType()!=10)return null;
            for(var item:list.elements()){
                if(!(item instanceof CompoundTag stack)||!STACK.containsAll(stack.children().keySet()))return null;
                var slot=ChunkSidecarNbt.number(stack.children().get("Slot"));
                var count=ChunkSidecarNbt.number(stack.children().get("count"));
                if(slot!=null&&!Double.isFinite(slot.doubleValue())||count!=null&&!Double.isFinite(count.doubleValue()))return null;
            }
        }
        return row;
    }

    private static boolean canonicalRecipes(Tag value){
        if(!(value instanceof CompoundTag recipes))return false;
        for(var entry:recipes.children().entrySet()){
            var name=BlockEntitySaveOracle.parseId(entry.getKey());
            if(!entry.getKey().equals(name.id())||!(entry.getValue() instanceof IntTag))return false;
        }
        return true;
    }

    private static Tag activeStation(WorldChunk body,CompoundTag row){
        var pos=position(row);
        if(pos.y()<body.minY()||pos.y()>=body.maxYExclusive())return row;
        int state=body.block(pos.x()&15,pos.y(),pos.z()&15);
        var registry=VanillaWorldRegistries.v26_4_1();
        var fields=row.children();String id=((StringTag)fields.get("id")).value();
        if(state<0||state>=ChunkProperties.vanilla26_4_1().stateCount()||!BlockEntityStates.hasBlockEntity(state)||
                registry.blockType(state)!=registry.blockTypeId(id))return row;
        boolean heat=HEAT_STATIONS.contains(id);
        var timers=heat?HEAT_FIELDS:BREW_FIELDS;
        var oldItems=fields.get("Items");
        if(oldItems instanceof ListTag list&&(list.elements().isEmpty()?list.elementType()==0:canonicalSlots(list,heat?3:5))&&
                fields.get(SPEED) instanceof FloatTag speed&&Float.floatToRawIntBits(speed.value())!=0x80000000&&
                (!heat||canonicalRecipes(fields.get(RECIPES)))&&timers.stream().allMatch(key->fields.get(key) instanceof IntTag))
            return row;
        var input=new HashMap<String,Tag>();
        if(oldItems!=null)input.put("Items",oldItems);
        for(String key:timers)if(fields.containsKey(key))input.put(key,fields.get(key));
        if(fields.containsKey(SPEED))input.put(SPEED,fields.get(SPEED));
        if(heat&&fields.containsKey(RECIPES))input.put(RECIPES,fields.get(RECIPES));
        Map<String,Tag> loaded;
        try{loaded=BlockEntitySaveOracle.readPendingContainer(id,input);}
        catch(IllegalArgumentException|UnsupportedOperationException unsupported){return row;}
        if(loaded==null||!(loaded.get("Items") instanceof ListTag)||!(loaded.get(SPEED) instanceof FloatTag)||
                timers.stream().anyMatch(key->!(loaded.get(key) instanceof IntTag))||
                heat&&!(loaded.get(RECIPES) instanceof CompoundTag))return row;
        var out=new LinkedHashMap<>(fields);
        out.put("Items",loaded.get("Items"));
        for(String key:timers)out.put(key,loaded.get(key));
        out.put(SPEED,loaded.get(SPEED));
        if(heat){
            var recipes=(CompoundTag)loaded.get(RECIPES);
            // Fully decoded recipe keys may gain a default namespace; retain the
            // original surviving order without widening partial-map behavior.
            if(fields.get(RECIPES) instanceof CompoundTag old){
                var ordered=new LinkedHashMap<String,Tag>();
                for(String key:old.children().keySet()){
                    String canonical=BlockEntitySaveOracle.parseId(key).id();
                    if(recipes.children().containsKey(canonical))ordered.put(canonical,recipes.children().get(canonical));
                }
                recipes.children().forEach(ordered::putIfAbsent);
                recipes=new CompoundTag(ordered);
            }
            out.put(RECIPES,recipes);
        }
        return out.equals(fields)?row:new CompoundTag(out);
    }

    private static Tag rewriteRows(ChunkNbtDocument doc,WorldChunk body,boolean packed){
        var old=doc.tag().children().get("block_entities");
        if(!(old instanceof ListTag rows)||rows.elements().isEmpty())return old;
        var seen=new HashSet<BlockPos>();var duplicates=new HashSet<BlockPos>();
        for(var entry:rows.elements()){
            var pos=position(entry);
            if(pos!=null&&!seen.add(pos))duplicates.add(pos);
        }
        List<Tag> next=null;
        for(int i=0;i<rows.elements().size();i++){
            var entry=rows.elements().get(i);var candidate=row(doc,entry,packed);
            if(candidate==null&&packed)candidate=typedPackedRow(doc,entry);
            boolean plain=false;
            if(candidate==null&&!packed){
                candidate=activePlainRow(doc,entry);
                plain=candidate!=null;
            }
            boolean station=false;
            if(candidate==null&&!packed){
                candidate=stationRow(doc,entry);
                station=candidate!=null;
            }
            if(candidate==null||duplicates.contains(position(candidate)))continue;
            Tag normalized=packed?resolve(doc,body,candidate).<Tag>map(t->t).orElse(entry):
                    station?activeStation(body,candidate):plain?activePlainContainer(body,candidate):activeContainer(body,candidate);
            if(normalized.equals(entry))continue;
            if(next==null)next=new ArrayList<>(rows.elements());
            next.set(i,normalized);
        }
        return next==null?old:new ListTag(10,next);
    }

    /** Read-only cached packet projection tries each waiting row independently. */
    static Tag projectedRows(ChunkNbtDocument doc,WorldChunk body){return rewriteRows(doc,body,true);}

    private static Optional<ChunkNbtDocument> rewrite(ChunkNbtDocument doc,WorldChunk body,boolean packed){
        var rows=rewriteRows(doc,body,packed);
        if(rows==doc.tag().children().get("block_entities"))return Optional.empty();
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("block_entities",rows);
        return Optional.of(doc.withTag(new CompoundTag(fields)));
    }

    /** Normalize known active rows with the codecs already available at first FULL admission. */
    public static Optional<ChunkNbtDocument> normalizeActive(ChunkNbtDocument doc,WorldChunk body){
        return rewrite(doc,body,false);
    }

    /** Campfires, shelves, pots, literal signs and banners expose their loaded fields in the existing public stock projection.
     * Retain the exact packet order and all other projections; only replace a
     * visible entry that already matches the native stock before-image. */
    public static ChunkPacket projectNormalizedActive(ChunkPacket packet,ChunkNbtDocument before,ChunkNbtDocument after){
        if(!(before.tag().children().get("block_entities") instanceof ListTag oldRows)||
                !(after.tag().children().get("block_entities") instanceof ListTag newRows)||
                oldRows.elements().size()!=newRows.elements().size())return packet;
        List<ChunkPacket.BlockEntity> projected=null;
        for(int i=0;i<oldRows.elements().size();i++){
            var old=oldRows.elements().get(i);var next=newRows.elements().get(i);
            if(old==next||!(old instanceof CompoundTag prior)||!(next instanceof CompoundTag normalized)||
                    !(prior.children().get("id") instanceof StringTag id)||
                    !(id.value().equals("minecraft:campfire")||id.value().equals(SHELF)||id.value().equals(POT)||
                            id.value().equals(SIGN)||id.value().equals(HANGING_SIGN)||id.value().equals(BANNER))||
                    !Objects.equals(prior.children().get("id"),normalized.children().get("id")))continue;
            var oldProjection=FreshStockLighting.project(packet.position(),prior);
            var newProjection=FreshStockLighting.project(packet.position(),normalized);
            if(oldProjection.isEmpty()||newProjection.isEmpty()||oldProjection.equals(newProjection))continue;
            int at=packet.blockEntities().indexOf(oldProjection.orElseThrow());
            if(at<0)continue; // an intentionally absent or non-stock projection remains unchanged
            if(projected==null)projected=new ArrayList<>(packet.blockEntities());
            projected.set(at,newProjection.orElseThrow());
        }
        return projected==null?packet:new ChunkPacket(packet.position(),packet.heightmaps(),packet.sections(),projected,packet.light());
    }

    public static Optional<ChunkNbtDocument> afterMarks(ChunkNbtDocument doc,WorldChunk body){
        if(SavedPostProcessing.hasMarks(doc))return Optional.empty();
        return rewrite(doc,body,true);
    }
}
