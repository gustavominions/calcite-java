package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.TcpFrameCodec;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.io.IOException;

/** One frozen world's block-state representations, with an immutable connection-local fallback map. */
public final class StockChunkBlockView {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int STATES=STOCK.blockStates().size();
    private static final int BITS=Integer.SIZE-Integer.numberOfLeadingZeros(STATES-1);
    private final GeneratedBlockRegistry registry;
    private final int[] shown;
    private final Map<Integer,Integer> fallback;
    private final StockBlockEntityView entities;
    private final SyncedBiomeView biomes;
    private final StockBlockTypes types;
    private final GeneratedBlockEntityDeclarations.Bound declaredEntities;

    private StockChunkBlockView(GeneratedBlockRegistry registry,int[] shown,Map<Integer,Integer> fallback,StockBlockEntityView entities,SyncedBiomeView biomes,StockBlockTypes types,GeneratedBlockEntityDeclarations.Bound declaredEntities) {
        this.registry=registry;this.shown=shown;this.fallback=fallback;this.entities=entities;this.biomes=biomes;this.types=types;this.declaredEntities=declaredEntities;
    }

    /** Only already-approved stock representations. This does not admit plugin definitions or verify physics. */
    public static StockChunkBlockView of(GeneratedBlockRegistry registry,Map<Tag,String> approved) {
        Objects.requireNonNull(registry);
        if(!registry.hasStockPrefix())throw new IllegalArgumentException("missing stock state registry");
        var ids=new int[registry.names().size()-STATES];
        Arrays.fill(ids,-1);
        for(var row:Map.copyOf(approved).entrySet()) {
            var name=row.getKey();
            int state=registry.names().decode(name);
            if(state<STATES||!registry.names().encode(state).equals(name))
                throw new IllegalArgumentException("not a canonical custom state");
            // The durable spelling of a declared default is just its block name.
            // Native ClientFacts.shown receives the full current property values even
            // for that default, so don't inherit the shown block's unrelated defaults.
            Tag full=registry.names() instanceof GeneratedStateCodec codec?codec.encodeFull(state):name;
            ids[state-STATES]=matchingState(full,row.getValue());
        }
        return new StockChunkBlockView(registry,ids,Map.of(),StockBlockEntityView.EMPTY,null,StockBlockTypes.EMPTY,null);
    }

    /** An already approved complete declared view also knows the true block-type
     * defaults from the typed codec. This does not approve template/shown metadata,
     * admit a plugin, or waive the caller's stock-client compatibility check. */
    public static StockChunkBlockView ofDeclared(GeneratedBlockDeclarations.Bound declared,Map<Tag,String> approved) {
        var registry=declared.registry();
        return of(registry,approved).withBlockTypeDefaults(declaredDefaults(registry.stateCodec()));
    }

    /** Consume the declaration's requested shown states only with a complete,
     * independently approved canonical-name -> exact stock state receipt. This
     * is not the physics/client compatibility admission itself. */
    public static StockChunkBlockView ofApprovedDeclarations(GeneratedBlockDeclarations.Bound declared,Map<Tag,Integer> approvals) {
        var registry=declared.registry();var codec=registry.stateCodec();
        var expected=new int[codec.size()-STATES];Arrays.fill(expected,-1);
        var approved=Map.copyOf(approvals);
        if(approved.size()!=expected.length)throw new IllegalArgumentException("incomplete declared view approval");
        for(var row:approved.entrySet()){
            int state=codec.decode(row.getKey());
            if(state<STATES||!codec.encode(state).equals(row.getKey())||declared.shown(state)!=row.getValue())
                throw new IllegalArgumentException("declared shown state was not approved");
            expected[state-STATES]=row.getValue();
        }
        for(int shown:expected)if(shown<0)throw new IllegalArgumentException("incomplete declared view approval");
        var view=new StockChunkBlockView(registry,expected,Map.of(),StockBlockEntityView.EMPTY,null,StockBlockTypes.EMPTY,null);
        return view.withBlockTypeDefaults(declaredDefaults(codec));
    }

    private static List<Tag> declaredDefaults(GeneratedStateCodec codec) {
        var defaults=new ArrayList<Tag>();
        for(int type=STOCK.blockTypeCount();type<codec.blockTypeCount();type++)
            defaults.add(codec.encode(codec.defaultState(type)));
        return defaults;
    }

    /** Explicit state pairs apply to this connection only. Many server states may share one stock ID. */
    public StockChunkBlockView withFallbacks(Map<Integer,Integer> pairs) {
        var copy=Map.copyOf(pairs);
        for(var pair:copy.entrySet())
            if(pair.getKey()<0||pair.getKey()>=registry.names().size()||pair.getValue()<0||pair.getValue()>=STATES)
                throw new IllegalArgumentException("fallback outside source or stock registry");
        return new StockChunkBlockView(registry,shown,copy,entities,biomes,types,declaredEntities);
    }

    public StockChunkBlockView withBlockEntities(List<StockBlockEntityView.Type> ordered) {
        return new StockChunkBlockView(registry,shown,fallback,StockBlockEntityView.of(registry,shown,ordered),biomes,types,null);
    }
    /** Bind actual typed block->entity associations in their frozen type order.
     * Existing shown-state approvals still govern the resulting stock type. */
    public StockChunkBlockView withDeclaredBlockEntities(GeneratedBlockEntityDeclarations.Bound declared) {
        if(declared.registry()!=registry)throw new IllegalArgumentException("declared block entity registry differs");
        return new StockChunkBlockView(registry,shown,fallback,StockBlockEntityView.of(registry,shown,declared.viewTypes()),biomes,types,declared);
    }
    public StockChunkBlockView withStockEntityRemap(Map<Integer,Integer> pairs) {
        return new StockChunkBlockView(registry,shown,fallback,entities.withStockRemap(pairs),biomes,types,declaredEntities);
    }
    public StockChunkBlockView withSyncedBiomes(SyncedBiomeView view) {
        return new StockChunkBlockView(registry,shown,fallback,entities,Objects.requireNonNull(view),types,declaredEntities);
    }
    /** Defaults must cover the complete set of frozen custom block types in server registry order. */
    public StockChunkBlockView withBlockTypeDefaults(List<Tag> defaults) {
        return new StockChunkBlockView(registry,shown,fallback,entities,biomes,StockBlockTypes.of(registry,shown,defaults),declaredEntities);
    }
    public byte[] configurationBlockTags(byte[] packet)throws ProtocolException {
        return StockBlockTypes.tags(MinecraftProtocol.State.CONFIGURATION,packet,shown.length!=0,!fallback.isEmpty());
    }
    SyncedBiomeView syncedBiomes(){return biomes;}
    int serverEntity(String name) { return entities.serverId(name); }
    boolean serverEntitySynced(int id) { return entities.serverSynced(id); }

    /** Native update_packet + BlockEntityDef.sync, restricted to an explicitly
     * bound declared recipient and a supplied existing lit typed document.
     * This is pure read projection, never missing block entity construction. */
    Optional<byte[]> declaredEntityUpdate(ChunkNbtDocument document,SavedChunkFeed.Dimension bounds,BlockPos at)throws IOException{
        if(declaredEntities==null||declaredEntities.registry()!=registry||biomes!=null)
            throw new IOException("declared stock block entity update requires its bound epoch");
        try{
            var root=document.tag().children();
            if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(root.get("DataVersion"))||
                    !new IntTag(bounds.minSection()).equals(root.get("yPos"))||
                    !(root.get("isLightOn") instanceof ByteTag lit)||lit.value()==0||
                    document.status().filter(status->status.equals("minecraft:full")||status.equals("full")).isEmpty())
                throw new IOException("declared block entity update requires its lit FULL");
            if(!document.position().equals(at.chunk())||at.y()<bounds.minY()||at.y()>=bounds.maxY()||
                    at.x()<-30_000_000||at.x()>=30_000_000||at.z()<-30_000_000||at.z()>=30_000_000)
                throw new IOException("declared block entity update outside its column");
            var codec=registry.stateCodec();
            // Inspect the actual typed state at the requested position; no
            // unrelated terrain decode, lighting, disk reopen or guessed owner.
            int state=0;var sections=new java.util.HashSet<Integer>();
            for(var section:document.sections()){
                if(!sections.add(section.y()))throw new IOException("duplicate typed section");
                if(section.y()==at.y()>>4)
                    state=section.palette(RuntimePalette.Kind.BLOCK_STATES,codec)
                            .map(p->p.get(at.x()&15,at.y()&15,at.z()&15)).orElse(0);
            }
            if(state<STATES)return Optional.empty(); // stock has its existing producer
            int server=entities.typeForBlock(codec.blockName(codec.blockType(state)));
            if(server<0||!entities.serverSynced(server)||entities.clientType(server)<0)return Optional.empty();
            var raw=root.get("block_entities");CompoundTag picked=null;
            if(raw!=null&&!(raw instanceof ListTag))throw new IOException("invalid typed block entity rows");
            if(raw instanceof ListTag rows)for(Tag value:rows.elements()){
                if(!(value instanceof CompoundTag saved))continue;var fields=saved.children();
                if(!(fields.get("x") instanceof IntTag x)||x.value()!=at.x()||
                        !(fields.get("y") instanceof IntTag y)||y.value()!=at.y()||
                        !(fields.get("z") instanceof IntTag z)||z.value()!=at.z())continue;
                if(picked!=null)throw new IOException("duplicate typed block entity at update position");
                picked=saved;
            }
            if(picked==null)return Optional.empty();
            if(!(picked.children().get("id") instanceof StringTag name)||entities.serverId(name.value())!=server)
                throw new IOException("typed block entity record differs from its current declared state");
            if(!(StockBlockEntityView.customUpdateTag(picked) instanceof CompoundTag update))
                throw new IOException("unsupported declared stock update tag");
            byte[] packet=new calcite.wire.PlayBlockEntityDataPacket(at,server,update).encode();
            byte[] projected=projectDelta(packet);
            return projected.length==0?Optional.empty():Optional.of(projected);
        }catch(IllegalArgumentException invalid){throw new IOException("invalid typed block entity update source",invalid);}
    }

    /** ClientFacts.shown: inherit valid common property values; explicit shown properties override those. */
    static int matchingState(Tag name,String text) {
        int open=text.indexOf('[');
        String key=open<0?text:text.substring(0,open);
        if(key.indexOf(':')<0)key="minecraft:"+key;
        else if(key.startsWith(":"))key="minecraft"+key;
        var block=STOCK.definedBlock(key);
        if(block==null)throw new IllegalArgumentException("unknown shown block: "+key);
        var props=new HashMap<String,Tag>();
        if(name instanceof CompoundTag c && c.children().get("properties") instanceof CompoundTag p)
            for(var prop:block.props()) {
                if(p.children().get(prop.name()) instanceof StringTag value && known(prop,value.value()))
                    props.put(prop.name(),value);
            }
        if(open>=0) {
            if(!text.endsWith("]"))throw new IllegalArgumentException("invalid shown state: "+text);
            var inner=text.substring(open+1,text.length()-1);
            if(!inner.isEmpty())for(var entry:inner.split(",",-1)) {
                var pair=entry.split("=",-1);
                if(pair.length!=2)throw new IllegalArgumentException("invalid shown property: "+entry);
                var property=pair[0].strip();var value=pair[1].strip();
                if(Arrays.stream(block.props()).noneMatch(p->p.name().equals(property)&&known(p,value)))
                    throw new IllegalArgumentException("unknown shown property or value: "+entry);
                props.put(property,new StringTag(value));
            }
        }
        return STOCK.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(key),"properties",new CompoundTag(props))));
    }

    private static boolean known(VanillaWorldRegistries.Property property,String value) {
        return Arrays.asList(property.options()).contains(value);
    }

    GeneratedBlockRegistry registry() { return registry; }

    public int clientState(int id) throws ProtocolException {
        if(id<0||id>=registry.names().size())throw new ProtocolException("unknown server block state: "+id);
        var direct=fallback.get(id);
        if(direct!=null)return direct;
        if(id<STATES)return id;
        int view=shown[id-STATES];
        if(view<0)throw new ProtocolException("no approved stock representation for block state "+id);
        return fallback.getOrDefault(view,view);
    }

    private static final int BLOCK_UPDATE=packet("block_update"),TRANSIENT=packet("add_transient_block"),
            SECTION_UPDATE=packet("section_blocks_update"),LEVEL_EVENT=packet("level_event"),BLOCK_EVENT=packet("block_event"),ENTITY_DATA=packet("block_entity_data"),CHUNKS_BIOMES=packet("chunks_biomes"),TAGS=packet("update_tags"),STATS=packet("award_stats"),
            PARTICLES=packet("level_particles"),METADATA=packet("set_entity_data"),EXPLODE=packet("explode"),SPAWN=packet("add_entity"),DEBUG_BLOCK=packet("debug/block_value");

    private static final java.util.Set<Integer> STACK_PACKETS=java.util.Set.of(PARTICLES,METADATA,EXPLODE,
            packet("set_cursor_item"),packet("set_player_inventory"),packet("set_equipment"),packet("container_set_content"),
            packet("container_set_slot"),packet("place_ghost_recipe"),packet("recipe_book_add"),packet("merchant_offers"),
            packet("update_advancements"),packet("update_recipes"));
    int clientType(int id)throws ProtocolException {return types.eventId(id);}
    boolean dedupTypeSets(){return !fallback.isEmpty();}

    private static final int DEBUG_BEE_HIVES=7;

    private static int packet(String name) {
        int id=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);
        if(id<0)throw new IllegalStateException("missing Play packet "+name);
        return id;
    }

    /** Outbound Play deltas only. The initial FULL was already projected before entering its reader cache. */
    public byte[] projectDelta(byte[] body) throws ProtocolException {
        var in=new PacketReader(body);
        int id=in.varInt();
        if((id==SPAWN||id==DEBUG_BLOCK)&&(shown.length!=0||!fallback.isEmpty())) {
            if(id==SPAWN) {
                if(!calcite.wire.PlayEntityPackets.seekStockFallingState(in))return body;
            } else {
                in.i64();
                if(in.varInt()!=DEBUG_BEE_HIVES||!in.bool())return body;   // only a present bee hive names a block type
            }
            int at=in.position(),original=in.varInt();
            if(id==SPAWN)in.finish();
            int client=id==SPAWN?clientState(original):types.eventId(original);
            if(original==client)return body;
            return new PacketWriter(body.length).raw(Arrays.copyOf(body,at)).varInt(client)
                    .raw(in.bytes(in.remaining())).toByteArray();
        }
        if((shown.length!=0||!fallback.isEmpty())&&STACK_PACKETS.contains(id)){
            try{return RecipientStackPackets.project(body,null,this);}
            catch(ProtocolException invalid){throw invalid;}
            catch(java.io.IOException invalid){throw new ProtocolException("invalid registry-bound item packet",invalid);}
        }
        if(id==TAGS) {
            var tags=StockBlockTypes.tags(MinecraftProtocol.State.PLAY,body,shown.length!=0,!fallback.isEmpty());
            return biomes==null?tags:biomes.tagPacket(MinecraftProtocol.State.PLAY,tags);
        }
        if(id==STATS&&shown.length!=0)return StockBlockTypes.stats(body,id,in);
        if(id==CHUNKS_BIOMES) {
            var out=new PacketWriter(body.length).varInt(id);
            int n=in.count(in.remaining());
            out.varInt(n);
            for(int i=0;i<n;i++) {
                out.i64(in.i64());
                byte[] data=in.byteArray(in.remaining());
                var src=new PacketReader(data);var dst=new PacketWriter(data.length);int count=0;
                while(src.remaining()!=0) {
                    if(++count>254)throw new ProtocolException("too many biome sections");
                    palette(src,dst,false);
                }
                out.byteArray(dst.toByteArray(),TcpFrameCodec.MAX_INFLATED_BYTES);
                if(out.size()>TcpFrameCodec.MAX_INFLATED_BYTES)throw new ProtocolException("oversized biome updates");
            }
            if(in.remaining()>TcpFrameCodec.MAX_INFLATED_BYTES-out.size())throw new ProtocolException("oversized biome updates");
            return out.raw(in.bytes(in.remaining())).toByteArray();
        }
        if(id==ENTITY_DATA) {
            long pos=in.i64();int kind=in.varInt(),client=entities.clientType(kind);
            if(client==kind)return body;
            if(client<0)return new byte[0];
            return new PacketWriter(body.length).varInt(id).i64(pos).varInt(client).raw(in.bytes(in.remaining())).toByteArray();
        }
        if(id==BLOCK_EVENT) {
            long pos=in.i64();int b0=in.u8(),b1=in.u8(),type=in.varInt(),client=types.eventId(type);
            if(client==type)return body;
            return new PacketWriter(body.length).varInt(id).i64(pos).u8(b0).u8(b1).varInt(client)
                    .raw(in.bytes(in.remaining())).toByteArray();
        }
        if(id!=BLOCK_UPDATE&&id!=TRANSIENT&&id!=SECTION_UPDATE&&id!=LEVEL_EVENT)return body;
        var out=new PacketWriter(body.length).varInt(id);
        if(id==LEVEL_EVENT) {
            int kind=in.i32();
            if(kind!=2001&&kind!=2014&&kind!=3008)return body;
            out.i32(kind).i64(in.i64()).i32(clientState(in.i32()));
        } else {
            out.i64(in.i64());
            if(id==SECTION_UPDATE) {
                int n=in.count(4096);
                out.varInt(n);
                for(int i=0;i<n;i++) {
                    long packed=in.varLong(),state=packed>>>12;
                    if(state>Integer.MAX_VALUE)throw new ProtocolException("section block state outside registry");
                    out.varLong(((long)clientState((int)state)<<12)|(packed&4095));
                }
            } else out.varInt(clientState(in.varInt()));
        }
        return out.raw(in.bytes(in.remaining())).toByteArray();
    }

    ChunkPacket project(ChunkPacket source) throws ProtocolException {
        byte[] sections=source.sections();
        var in=new PacketReader(sections);
        var out=new PacketWriter(sections.length);
        int count=0;
        while(in.remaining()>0) {
            if(++count>254)throw new ProtocolException("too many chunk sections");
            out.i32(in.i32());
            palette(in,out,true);
            palette(in,out,false);
            if(out.size()>2_097_152)throw new ProtocolException("mapped chunk exceeds section limit");
        }
        var kept=new ArrayList<ChunkPacket.BlockEntity>();
        for(var entry:source.blockEntities()) {
            int kind=entities.clientType(entry.kind());
            if(kind>=0)kept.add(kind==entry.kind()?entry:new ChunkPacket.BlockEntity(entry.packedXz(),entry.y(),kind,entry.data()));
        }
        return new ChunkPacket(source.position(),source.heightmaps(),out.toByteArray(),kept,source.light());
    }

    /** server/client_ids.calx: retain local slots and padding, repack global IDs in non-straddling longs. */
    private void palette(PacketReader in,PacketWriter out,boolean blocks) throws ProtocolException {
        int bits=in.u8();
        if(bits==0) {
            out.u8(0).varInt(paletteId(in,blocks));
            return;
        }
        if(bits>32)throw new ProtocolException("invalid section palette width: "+bits);
        int size=4096,per=64/bits;
        if(bits<=8) {
            if(blocks&&bits<4)throw new ProtocolException("invalid local block palette width");
            int n=in.count(1<<bits);
            if(n==0)throw new ProtocolException("empty local palette");
            out.u8(bits).varInt(n);
            for(int i=0;i<n;i++)out.varInt(paletteId(in,blocks));
            out.raw(in.bytes(((size+per-1)/per)*8));
            return;
        }
        if(!blocks&&biomes==null)throw new ProtocolException("unsupported global biome registry");
        int width=blocks?BITS:biomes.width(bits);
        out.u8(width);
        long mask=(1L<<bits)-1,word=0,packed=0;
        int targetPer=64/width;
        if(!blocks&&width==bits&&!biomes.remapped()) {
            // Native keeps the source padding in this case; validate every actual ID before publishing.
            for(int i=0;i<size;i+=per) {
                word=in.i64();
                for(int j=0;j<Math.min(per,size-i);j++)biomes.client((int)((word>>>(j*bits))&mask));
                out.i64(word);
            }
            return;
        }
        for(int i=0;i<size;i++) {
            if(i%per==0)word=in.i64();
            int id=(int)((word>>>(i%per*bits))&mask);
            int mapped=blocks?clientState(id):biomes.client(id);
            packed|=(long)mapped<<(i%targetPer*width);
            if((i+1)%targetPer==0||i+1==size) { out.i64(packed);packed=0; }
        }
    }

    private int paletteId(PacketReader in,boolean blocks)throws ProtocolException {
        return blocks?clientState(in.varInt()):biomes==null?in.ordinal(STOCK.biomes().size()):biomes.client(in.varInt());
    }
}
