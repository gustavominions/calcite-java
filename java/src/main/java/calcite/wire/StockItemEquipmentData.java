package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemUseData.References;
import calcite.wire.StockItemUseData.Registry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Detached stored equipment fields. They do not equip anything or change block permissions. */
public final class StockItemEquipmentData {
    public static final int RULES = 32;
    private static final String DEFAULTS = "/calcite/wire/stock-detached-equipment-26.4.1.tsv";
    private StockItemEquipmentData() {}

    public enum Slot { MAINHAND, FEET, LEGS, CHEST, HEAD, OFFHAND, BODY, SADDLE }
    public static Slot slot(String name) {
        for (var slot : Slot.values()) if (slot.name().toLowerCase(Locale.ROOT).equals(name)) return slot;
        return null;
    }

    public record Rule(References blocks, Float speed, Boolean drops) {
        public Rule {
            if (blocks.registry() != Registry.BLOCKS || speed != null && !(speed > 0 && Float.isFinite(speed)))
                throw new IllegalArgumentException("invalid stock mining rule");
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("blocks", blocks.saved());
            if (speed != null) fields.put("speed", new FloatTag(speed));
            if (drops != null) fields.put("correct_for_drops", flag(drops));
            return new CompoundTag(fields);
        }
    }

    public record Tool(List<Rule> rules, float speed, int damage, boolean creative) implements ScalarItemStacks.Value {
        public Tool {
            rules = List.copyOf(rules);
            if (rules.size() > RULES || !Float.isFinite(speed) || damage < 0)
                throw new IllegalArgumentException("invalid stock mining descriptor");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("rules", new ListTag(rules.isEmpty() ? 0 : 10, rules.stream().map(r -> (Tag)r.saved()).toList()));
            if (speed != 1F) fields.put("default_mining_speed", new FloatTag(speed));
            if (damage != 1) fields.put("damage_per_block", new IntTag(damage));
            if (!creative) fields.put("can_destroy_blocks_in_creative", flag(false));
            return new CompoundTag(fields);
        }
        static Tool read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            var rules = new ArrayList<Rule>();
            int count = r.count(RULES);
            try {
                for (int i = 0; i < count; i++) {
                    var blocks = References.read(items,r,Registry.BLOCKS);
                    Float speed = r.bool() ? r.f32() : null;
                    Boolean drops = r.bool() ? r.bool() : null;
                    rules.add(new Rule(blocks,speed,drops));
                }
                return new Tool(rules,r.f32(),r.varInt(),r.bool());
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock mined block metadata"); }
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.varInt(rules.size());
            for (Rule rule : rules) {
                rule.blocks().write(items,w);
                w.bool(rule.speed() != null);
                if (rule.speed() != null) w.f32(rule.speed());
                w.bool(rule.drops() != null);
                if (rule.drops() != null) w.bool(rule.drops());
            }
            w.f32(speed).varInt(damage).bool(creative);
        }
    }

    public record DirectSound(Float fixedRange) {}
    private record SoundHolder(String id, DirectSound direct) {}

    public record Equippable(Slot slot, String equipSound, String asset, String cameraOverlay, References entities,
                             boolean dispensable, boolean swappable, boolean damageOnHurt,
                             boolean equipOnInteract, boolean canBeSheared, String shearingSound,
                             DirectSound directEquipSound, DirectSound directShearingSound)
            implements ScalarItemStacks.Value {
        public Equippable(Slot slot, String equipSound, String asset, String cameraOverlay, References entities,
                          boolean dispensable, boolean swappable, boolean damageOnHurt,
                          boolean equipOnInteract, boolean canBeSheared, String shearingSound) {
            this(slot,equipSound,asset,cameraOverlay,entities,dispensable,swappable,damageOnHurt,equipOnInteract,
                    canBeSheared,shearingSound,null,null);
        }
        public Equippable {
            Objects.requireNonNull(slot);
            checkId(equipSound); checkId(asset); checkId(cameraOverlay); checkId(shearingSound);
            if (directEquipSound != null && equipSound == null || directShearingSound != null && shearingSound == null)
                throw new IllegalArgumentException("direct stock equipment sound requires an identifier");
            if (entities != null && entities.registry() != Registry.ENTITIES)
                throw new IllegalArgumentException("invalid stock allowed entity types");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("slot", new StringTag(slot.name().toLowerCase(Locale.ROOT)));
            if (equipSound != null) fields.put("equip_sound", savedSound(equipSound,directEquipSound));
            if (asset != null) fields.put("asset_id", new StringTag(asset));
            if (cameraOverlay != null) fields.put("camera_overlay", new StringTag(cameraOverlay));
            if (entities != null) fields.put("allowed_entities", entities.saved());
            if (!dispensable) fields.put("dispensable", flag(false));
            if (!swappable) fields.put("swappable", flag(false));
            if (!damageOnHurt) fields.put("damage_on_hurt", flag(false));
            if (equipOnInteract) fields.put("equip_on_interact", flag(true));
            if (canBeSheared) fields.put("can_be_sheared", flag(true));
            if (shearingSound != null) fields.put("shearing_sound", savedSound(shearingSound,directShearingSound));
            return new CompoundTag(fields);
        }
        static Equippable read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            int index = r.varInt();
            Slot slot = index < 0 || index >= Slot.values().length ? Slot.MAINHAND : Slot.values()[index];
            try {
                SoundHolder equip=readSound(items,r);
                String asset=readId(r), overlay=readId(r);
                References entities=r.bool()?References.read(items,r,Registry.ENTITIES):null;
                boolean dispensable=r.bool(), swappable=r.bool(), damage=r.bool(), interact=r.bool(), sheared=r.bool();
                SoundHolder shear=readSound(items,r);
                return new Equippable(slot,equip.id(),asset,overlay,entities,dispensable,swappable,damage,interact,sheared,
                        shear.id(),equip.direct(),shear.direct());
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock equipment metadata"); }
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.varInt(slot.ordinal());
            writeSound(items,w,equipSound,directEquipSound);
            writeId(w,asset);
            writeId(w,cameraOverlay);
            w.bool(entities != null);
            if (entities != null) entities.write(items,w);
            w.bool(dispensable).bool(swappable).bool(damageOnHurt).bool(equipOnInteract).bool(canBeSheared);
            writeSound(items,w,shearingSound,directShearingSound);
        }
    }

    public record Visibility(References entities, float amount) implements ScalarItemStacks.Value {
        public Visibility {
            if (entities.registry() != Registry.ENTITIES || !(amount >= 0 && amount <= 10))
                throw new IllegalArgumentException("invalid stock visibility");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("targeting_entity_types", entities.saved());
            fields.put("visibility", new FloatTag(amount));
            return new CompoundTag(fields);
        }
        static Visibility read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            try { return new Visibility(References.read(items,r,Registry.ENTITIES), r.f32()); }
            catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock visibility"); }
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException { entities.write(items,w); w.f32(amount); }
    }

    private static void checkId(String value) {
        if (value != null && !ScalarItemStacks.stockModelId(value)) throw new IllegalArgumentException("invalid stock equipment ID");
    }
    private static Tag savedSound(String id, DirectSound direct) {
        var name=new StringTag(id);
        if(direct==null)return name;
        Float range=direct.fixedRange();
        return new CompoundTag(range==null?Map.of("sound_id",name):
                Map.of("sound_id",name,"range",new FloatTag(range==0f?0f:range)));
    }
    private static SoundHolder readSound(ScalarItemStacks items, PacketReader r) throws ProtocolException {
        if(!r.bool())return new SoundHolder(null,null);
        int id=r.varInt();
        if(id<0)throw new ProtocolException("negative stock equipment sound holder");
        if(id==0)return new SoundHolder(ConfigurationPackets.id(r.string(256)),new DirectSound(r.bool()?r.f32():null));
        try { return new SoundHolder(items.stockBreakSoundName(id-1),null); }
        catch(IndexOutOfBoundsException unknown) { throw new ProtocolException("unknown stock equipment sound"); }
    }
    private static void writeSound(ScalarItemStacks items,PacketWriter w,String id,DirectSound direct)
            throws ProtocolException {
        if(direct==null) {
            StockItemUseData.writeSound(items,w,id);
            return;
        }
        Float range=direct.fixedRange();
        w.bool(true).varInt(0).string(id,256).bool(range!=null);
        if(range!=null)w.f32(range);
    }
    private static String readId(PacketReader r) throws ProtocolException {
        return r.bool()?ConfigurationPackets.id(r.string(256)):null;
    }
    private static void writeId(PacketWriter w,String id) {
        w.bool(id != null);
        if (id != null) w.string(id,256);
    }
    private static ByteTag flag(boolean value) { return new ByteTag((byte)(value ? 1 : 0)); }

    record Defaults(Map<Integer,Tool> tools, Map<Integer,Equippable> equipment, Map<Integer,Visibility> visibility) {}

    static Defaults loadDefaults(int size) throws IOException {
        var tools = new HashMap<Integer,Tool>();
        var equipment = new HashMap<Integer,Equippable>();
        var visibility = new HashMap<Integer,Visibility>();
        try (var data = StockItemEquipmentData.class.getResourceAsStream(DEFAULTS);
             var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(data), StandardCharsets.US_ASCII))) {
            if (!("R\t26.4.1\t" + size).equals(reader.readLine())) throw new IOException("wrong stock equipment profile");
            for (String row; (row = reader.readLine()) != null;) {
                String[] f = row.split("\t",-1);
                int id = Integer.parseInt(f[1]);
                if (id < 0 || id >= size) throw new IOException("invalid equipment fixture item");
                switch (f[0]) {
                    case "T" -> {
                        if (f.length < 5 || (f.length - 5) % 3 != 0) throw new IOException("invalid stock tool row");
                        var rules = new ArrayList<Rule>();
                        for (int i = 5; i < f.length; i += 3) rules.add(new Rule(references(f[i],Registry.BLOCKS),
                                f[i+1].equals("-") ? null : Float.valueOf(f[i+1]),
                                f[i+2].equals("-") ? null : fixtureFlag(f[i+2])));
                        if (tools.put(id,new Tool(rules,Float.parseFloat(f[2]),Integer.parseInt(f[3]),fixtureFlag(f[4]))) != null)
                            throw new IOException("duplicate stock tool row");
                    }
                    case "E" -> {
                        if (f.length != 13) throw new IOException("invalid stock equipment row");
                        var value = new Equippable(Slot.valueOf(f[2]),optional(f[3]),optional(f[4]),optional(f[5]),
                                f[6].equals("-") ? null : references(f[6],Registry.ENTITIES),fixtureFlag(f[7]),
                                fixtureFlag(f[8]),fixtureFlag(f[9]),fixtureFlag(f[10]),fixtureFlag(f[11]),optional(f[12]));
                        if (equipment.put(id,value) != null) throw new IOException("duplicate stock equipment row");
                    }
                    case "V" -> {
                        if (f.length != 4 || visibility.put(id,new Visibility(references(f[2],Registry.ENTITIES),Float.parseFloat(f[3]))) != null)
                            throw new IOException("invalid or duplicate stock visibility row");
                    }
                    default -> throw new IOException("unknown item equipment row");
                }
            }
        }
        return new Defaults(Map.copyOf(tools),Map.copyOf(equipment),Map.copyOf(visibility));
    }

    private static References references(String value,Registry registry) {
        return value.startsWith("#") ? new References(registry,value.substring(1),List.of())
                : new References(registry,null,value.isEmpty() ? List.of() : List.of(value.split(",")));
    }
    private static String optional(String value) { return value.equals("-") ? null : value; }
    private static boolean fixtureFlag(String flag) throws IOException {
        return switch (flag) {
            case "1" -> true;
            case "0" -> false;
            default -> throw new IOException("invalid stock equipment flag");
        };
    }
}
