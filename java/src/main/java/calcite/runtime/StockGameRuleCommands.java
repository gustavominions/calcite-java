package calcite.runtime;

import calcite.world.StockGameRules;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** GameRuleCommand query and set, following server/network.calx gamerule_command. */
public final class StockGameRuleCommands {
    private StockGameRuleCommands() {}

    /** The three client-facing rule changes in native rule_changed. The debug event
     * addresses the receiving player's own entity; the other two are global game events. */
    public enum ClientRule {
        REDUCED_DEBUG_INFO, IMMEDIATE_RESPAWN, LIMITED_CRAFTING;
        static ClientRule of(String name) {
            return switch(name) {
                case "reduced_debug_info" -> REDUCED_DEBUG_INFO;
                case "immediate_respawn" -> IMMEDIATE_RESPAWN;
                case "limited_crafting" -> LIMITED_CRAFTING;
                default -> null;
            };
        }
    }

    public record ClientChange(ClientRule rule,boolean enabled) {
        public ClientChange { java.util.Objects.requireNonNull(rule); }
        public byte[] packetFor(int entity) {
            if(rule==ClientRule.REDUCED_DEBUG_INFO)
                return calcite.wire.PlayJoinBootstrap.writeEntityEvent(
                        new calcite.wire.PlayJoinBootstrap.EntityEvent(entity,(byte)(enabled?22:23)));
            int event=rule==ClientRule.IMMEDIATE_RESPAWN?11:12;
            return calcite.wire.PlayLevelInfoPackets.writeGameEvent(
                    new calcite.wire.PlayLevelInfoPackets.GameEvent(event,enabled?1.0f:0.0f));
        }
    }

    /** Login's three flags come from the same live snapshot as later change notices,
     * rather than the SavedWorldStart flags captured when the world was opened. */
    static calcite.wire.PlayJoinPackets.Login currentLogin(calcite.wire.PlayJoinPackets.Login old,
            StockGameRules rules) {
        var values=rules.snapshot().values();
        return new calcite.wire.PlayJoinPackets.Login(old.entityId(),old.hardcore(),old.dimensions(),
                old.maxPlayers(),old.chunkRadius(),old.simulationDistance(),
                values.get("reduced_debug_info")!=0,values.get("immediate_respawn")==0,
                values.get("limited_crafting")!=0,old.spawn(),old.onlineMode(),old.enforcesSecureChat());
    }

    public interface RulesAccess {
        int gameRule(String name) throws IOException;
        boolean setGameRule(String name, int value) throws IOException;
    }

    public static Optional<List<byte[]>> execute(String command, int permission, boolean feedback,
            PreparedCohortService.Player player, RulesAccess rules,
            PreparedCohortService.CommandAccess access, StockGameRules definitions) throws IOException {
        if (permission < 2 || permission > 4) return Optional.empty();
        String[] parts = command.split(" ", -1);
        if (parts.length < 2 || parts.length > 3 || !parts[0].equals("gamerule")) return Optional.empty();
        String name = parts[1];
        if (name.startsWith("minecraft:")) name = name.substring(10);
        if (!definitions.known(name)) return Optional.empty();
        Integer given = parts.length == 3 ? definitions.parse(name, parts[2]) : null;
        if (parts.length == 3 && given == null) return Optional.empty();
        int current = rules.gameRule(name);
        boolean number = definitions.number(name);
        String shown = number ? Integer.toString(given == null ? current : given)
                : Boolean.toString((given == null ? current : given) != 0);
        String key = "commands.gamerule." + (given == null ? "query" : given == current ? "not_set" : "set");
        var message = new TranslatableText(key, Optional.empty(), List.of(
                new TranslatableText.Text(new NbtCodec.StringTag(name)),
                new TranslatableText.Text(new NbtCodec.StringTag(shown)))).toNbt();
        if (given != null && given == current)
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message, false).encode()));
        if (given != null) {
            boolean changed=rules.setGameRule(name,given);
            if(changed) {
                if(name.equals("advance_time"))access.publishClockChanges();
                else if(ClientRule.of(name)!=null)access.publishGameRuleChanges();
            }
        }
        if (!feedback) return Optional.of(List.of());
        if (given != null) {
            var admin = new TranslatableText("chat.type.admin", Optional.empty(), List.of(
                    new TranslatableText.Text(new NbtCodec.StringTag(player.name())),
                    new TranslatableText.Text(message))).toNbt();
            var fields = new HashMap<>(admin.children());
            fields.put("color", new NbtCodec.StringTag("gray"));
            fields.put("italic", new NbtCodec.ByteTag((byte) 1));
            access.notifyAdmins(player.id(), new PlayChatPresentation.SystemMessage(
                    new NbtCodec.CompoundTag(fields), false).encode());
        }
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message, false).encode()));
    }
}
