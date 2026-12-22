package calcite.world;

import calcite.wire.*;
import calcite.wire.MinecraftProtocol.State;
import java.io.IOException;
import java.util.*;

/** The damage_type layout sent to one client. No stock or shared configuration implicitly selects it. */
public final class SyncedDamageView {
    private final SyncedRegistryIds ids;
    private static final Map<Integer,ScalarItemStacks.Component> ITEM_FIELDS;
    static {
        var fields=new HashMap<Integer,ScalarItemStacks.Component>();
        for(var field:java.util.EnumSet.of(ScalarItemStacks.Component.DAMAGE_TYPE,ScalarItemStacks.Component.DAMAGE_RESISTANT,
                ScalarItemStacks.Component.DAMAGE,ScalarItemStacks.Component.GLINT_OVERRIDE,ScalarItemStacks.Component.CUSTOM_NAME,
                ScalarItemStacks.Component.LORE,ScalarItemStacks.Component.USE_REMAINDER,ScalarItemStacks.Component.SULFUR_CUBE_CONTENT,
                ScalarItemStacks.Component.CHARGED_PROJECTILES,ScalarItemStacks.Component.BUNDLE_CONTENTS,
                ScalarItemStacks.Component.CONTAINER,ScalarItemStacks.Component.POT_DECORATIONS))
            fields.put(ScalarItemStacks.builtin().componentId(field),field);
        ITEM_FIELDS=Map.copyOf(fields);
    }

    public SyncedDamageView(byte[] original,Map<Integer,Integer> server,SyncedRegistryIds.Connection mode,
                            Map<Integer,Integer> connection)throws IOException {
        ids=new SyncedRegistryIds("minecraft:damage_type",original,server,mode,connection);
    }
    public byte[] registryPacket(byte[] source)throws IOException{return ids.registryPacket(source);}
    public byte[] tagPacket(State phase,byte[] source)throws ProtocolException{return ids.tagPacket(phase,source);}

    /** Only known embedded ID boundaries may cross a non-identity layout. Never scan opaque component payloads. */
    public byte[] play(byte[] body)throws IOException {
        if(!ids.remapped())return body;
        var r=new PacketReader(body);int id=r.varInt();
        String kind=PacketRegistry.name(State.PLAY,PacketRegistry.Direction.CLIENTBOUND,id);
        switch(kind) {
            case "update_tags" -> {return tagPacket(State.PLAY,body);}
            case "damage_event" -> {
                r.varInt();
                var patch=new Edits(body);patch.damage(r);return patch.finish();
            }
            case "set_cursor_item","set_player_inventory","set_equipment","container_set_content","container_set_slot" -> {
                var patch=new Edits(body);
                switch(kind) {
                    case "set_player_inventory" -> {r.varInt();patch.stack(r);}
                    case "set_equipment" -> {
                        r.varInt();int part;
                        do{part=r.u8();patch.stack(r);}while(part>=128);
                    }
                    case "container_set_content","container_set_slot" -> {
                        r.varInt();r.varInt();
                        if(kind.equals("container_set_content")){int n=r.count(r.remaining());for(int i=0;i<n;i++)patch.stack(r);}
                        else r.i16();
                        patch.stack(r);
                    }
                    default -> patch.stack(r);
                }
                r.finish();return patch.finish();
            }
            case "level_particles","explode","set_entity_data" -> {
                var patch=new Edits(body);
                switch(kind){
                    case "level_particles" -> PlayParticlePackets.visitLevelItem(body,patch::particleTemplate);
                    case "explode" -> PlayExplosionPackets.visitItems(body,patch::particleTemplate);
                    default -> patch.metadata(r);
                }
                return patch.finish();
            }
            case "place_ghost_recipe" -> {
                var patch=new Edits(body);r.varInt();patch.recipe(r);r.finish();return patch.finish();
            }
            case "recipe_book_add" -> {
                int entries=r.count(r.remaining());var patch=new Edits(body);
                for(int i=0;i<entries;i++) {
                    r.varInt();patch.recipe(r);r.varInt();r.varInt();
                    if(r.bool()){
                        int slots=r.count(r.remaining());for(int j=0;j<slots;j++)patch.itemHolders(r);
                    }
                    r.u8();
                }
                r.bool();r.finish();return patch.finish();
            }
            case "merchant_offers" -> {
                r.varInt();int offers=r.count(r.remaining());var patch=new Edits(body);
                for(int i=0;i<offers;i++){
                    patch.cost(r);patch.stack(r);if(r.bool())patch.cost(r);
                    r.bytes(25); // offer flags, fixed-width prices, uses and XP are server values
                }
                r.varInt();r.varInt();r.bool();r.bool();r.finish();return patch.finish();
            }
            case "update_advancements" -> {
                var patch=new Edits(body);patch.advancementIcons(r);return patch.finish();
            }
            case "update_recipes" -> {
                int count=r.count(r.remaining());
                for(int i=0;i<count;i++){r.string(32767);int n=r.count(r.remaining());for(int j=0;j<n;j++)r.varInt();}
                int cuts=r.count(Math.min(65536,r.remaining()));var patch=new Edits(body);
                for(int i=0;i<cuts;i++){patch.itemHolders(r);patch.slotDisplay(r,0);}
                r.finish();return patch.finish();
            }
        }
        return body;
    }
    private static ProtocolException components(){return new ProtocolException("unsupported embedded item stream for damage type projection");}

    private final class Edits implements StockMetadataFields {
        private final byte[] input;
        private java.io.ByteArrayOutputStream out;
        private int copied;
        Edits(byte[] input){this.input=input;}
        void damage(PacketReader r)throws ProtocolException {
            int at=r.position(),value=r.varInt(),next=ids.client(value);
            if(value==next)return;
            replace(at,r.position(),new PacketWriter(5).varInt(next).toByteArray());
        }
        private void replace(int start,int end,byte[] bytes) {
            if(out==null)out=new java.io.ByteArrayOutputStream(input.length);
            out.write(input,copied,start-copied);out.writeBytes(bytes);copied=end;
        }
        private void resistance(PacketReader r)throws ProtocolException {
            int at=r.position(),n=r.varInt();
            if(n==0){ConfigurationPackets.id(r.string(32767));return;}
            if(n<0||n-1>65536||n-1>r.remaining())throw new ProtocolException("invalid damage type holder set count");
            if(!ids.fallback()){for(int i=1;i<n;i++)damage(r);return;}
            var kept=new LinkedHashSet<Integer>();boolean changed=false;
            for(int i=1;i<n;i++){
                int original=r.varInt(),mapped=ids.client(original);
                boolean first=kept.add(mapped);changed|=!first||original!=mapped;
            }
            if(changed){
                var w=new PacketWriter().varInt(1+kept.size());
                for(int value:kept)w.varInt(value);
                replace(at,r.position(),w.toByteArray());
            }
        }
        void itemHolders(PacketReader r)throws ProtocolException {
            int n=r.varInt();
            if(n==0){ConfigurationPackets.id(r.string(32767));return;}
            if(n<0||n-1>65536||n-1>r.remaining())throw new ProtocolException("invalid recipe ingredient holder set");
            for(int i=1;i<n;i++)r.varInt(); // item IDs are not damage type IDs
        }
        void recipe(PacketReader r)throws IOException {
            int kind=r.varInt();
            if(kind==1){r.varInt();r.varInt();}
            int inputs=switch(kind){
                case 0,1 -> r.count(r.remaining());
                case 2 -> 2;case 3 -> 1;case 4 -> 3;
                default -> throw components();
            };
            for(int i=0;i<inputs+2;i++)slotDisplay(r,0);
            if(kind==2){r.varInt();r.i32();} // duration and raw experience bits
        }
        void slotDisplay(PacketReader r,int depth)throws IOException {
            if(depth>=512)throw new ProtocolException("slot display nesting exceeds limit");
            int kind=r.varInt();
            switch(kind) {
                case 0,1 -> {}
                case 2 -> slotDisplay(r,depth+1);
                case 3 -> {slotDisplay(r,depth+1);r.varInt();}
                case 4 -> r.varInt();
                case 5 -> template(r,0);
                case 6 -> itemHolders(r);
                case 7,8,9 -> {
                    slotDisplay(r,depth+1);slotDisplay(r,depth+1);
                    if(kind==8&&r.varInt()==0){
                        ConfigurationPackets.id(r.string(32767));
                        passiveLabel(r);
                        r.bool();
                    }
                }
                case 10 -> {int n=r.count(Math.min(65536,r.remaining()));for(int i=0;i<n;i++)slotDisplay(r,depth+1);}
                default -> throw components();
            }
        }
        public void state(PacketReader r,boolean optional)throws ProtocolException {r.varInt();}
        public void item(PacketReader r)throws ProtocolException {stack(r);}
        public void particle(PacketReader r)throws ProtocolException {PlayParticlePackets.visitItemOption(r,this::particleTemplate);}
        void particleTemplate(PacketReader r)throws ProtocolException {
            r.varInt();if(r.varInt()>0)componentValues(r,true);
        }
        void metadata(PacketReader r)throws IOException {
            var end=StockParticleStates.walk(r,this);
            if(end==StockParticleStates.End.OPAQUE){
                // Unknown server serializers stop the native walk. Only admit a tail that the stock codec
                // can independently prove contains no unexamined item; never scan for a later field by bytes.
                for(var field:PlayEntityMetadata.read(input).fields())
                    if(field.value() instanceof PlayEntityMetadata.ItemStack v&&v.value()!=null)throw components();
                return;
            }
            if(end==StockParticleStates.End.CLOUD&&r.u8()!=255)throw components();
            r.finish();
        }
        void stack(PacketReader r)throws ProtocolException {
            if(r.varInt()<=0)return;
            r.varInt();componentValues(r,true);
        }
        void cost(PacketReader r)throws ProtocolException {
            r.varInt();r.varInt();componentValues(r,false);
        }
        void advancementIcons(PacketReader r)throws IOException {
            r.bool();int n=r.count(r.remaining());
            for(int i=0;i<n;i++){
                r.string(32767);if(r.bool())r.string(32767);
                if(r.bool()){
                    NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
                    template(r,0);r.varInt();
                    if((r.i32()&1)!=0)r.string(32767);
                }
                int groups=r.count(r.remaining());
                for(int j=0;j<groups;j++){
                    int names=r.count(r.remaining());for(int k=0;k<names;k++)r.string(32767);
                }
                r.bool();r.i32();r.i32();
            }
            // Removed names, criterion progress and timestamps have no item values. Keep that suffix verbatim.
        }
        private void template(PacketReader r,int depth)throws ProtocolException {
            r.varInt();r.varInt();componentValues(r,true,depth);
        }
        private void passiveLabel(PacketReader r)throws ProtocolException {
            try{
                var label=StockItemLabel.project(NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS));
                if(label==null||label.error()!=null||label.tag()==null)throw components();
            }catch(ProtocolException outside){throw outside;}
            catch(IOException malformed){throw new ProtocolException("invalid item label",malformed);}
        }
        private void componentValues(PacketReader r,boolean patch)throws ProtocolException {componentValues(r,patch,0);}
        private void componentValues(PacketReader r,boolean patch,int depth)throws ProtocolException {
            if(depth>=512)throw new ProtocolException("item component nesting exceeds limit");
            int add=r.count(Math.min(65536,r.remaining())),remove=patch?r.count(Math.min(65536,r.remaining())):0;
            for(int i=0;i<add;i++) {
                var kind=ITEM_FIELDS.get(r.varInt());
                if(kind==null)throw components();
                switch(kind){
                    case DAMAGE_TYPE -> damage(r);
                    case DAMAGE_RESISTANT -> resistance(r);
                    case DAMAGE -> r.varInt(); // wear is not a damage_type
                    case GLINT_OVERRIDE -> r.bool();
                    case CUSTOM_NAME -> passiveLabel(r);
                    case LORE -> {int n=r.count(Math.min(256,r.remaining()));for(int j=0;j<n;j++)passiveLabel(r);}
                    case USE_REMAINDER,SULFUR_CUBE_CONTENT -> template(r,depth+1);
                    case CHARGED_PROJECTILES,BUNDLE_CONTENTS,CONTAINER -> {
                        int max=kind==ScalarItemStacks.Component.CONTAINER?256:kind==ScalarItemStacks.Component.CHARGED_PROJECTILES?1024:r.remaining();
                        int n=r.count(Math.min(max,r.remaining()));
                        for(int j=0;j<n;j++)if(kind!=ScalarItemStacks.Component.CONTAINER||r.u8()!=0)template(r,depth+1);
                    }
                    case POT_DECORATIONS -> {for(int j=0;j<4;j++)if(r.bool())template(r,depth+1);}
                    default -> throw components();
                }
            }
            for(int i=0;i<remove;i++)r.varInt(); // removed component IDs carry no registry value
        }
        byte[] finish()throws ProtocolException {
            if(out==null)return input;
            if(out.size()>TcpFrameCodec.MAX_INFLATED_BYTES-(input.length-copied))throw new ProtocolException("remapped Play packet exceeds wire budget");
            out.write(input,copied,input.length-copied);return out.toByteArray();
        }
    }
}
