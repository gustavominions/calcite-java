package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.command.StockRecipeArguments;
import calcite.command.SignedMessageSelectors;
import calcite.wire.AuthenticatedPlayChat;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Player-source signed message commands. Delivery is owned by the signed chat audience. */
public final class StockSignedMessageCommands {
    private StockSignedMessageCommands() {}

    @FunctionalInterface public interface Sender {
        void send(AuthenticatedPlayChat.MessageAccepted message, UUID recipient, String chatType,
                  Tag senderName, Optional<Tag> targetName, Optional<Tag> shown) throws IOException;
    }
    public record Team(Tag displayName, List<UUID> members) {
        public Team { Objects.requireNonNull(displayName); members=List.copyOf(members); }
    }
    @FunctionalInterface public interface Teams {
        /** Return the source's current team and its admitted members, if any. */
        Optional<Team> team(UUID source) throws IOException;
    }
    @FunctionalInterface public interface Resolver {
        /** Resolve selectors for display, leaving the signed message unchanged. */
        Optional<Tag> resolve(String text, int permission, PreparedCohortService.Player source,
                              List<PreparedCohortService.Player> players) throws IOException;
    }
    @FunctionalInterface public interface Names {
        /** Player display name including team decoration. Empty means unavailable. */
        Optional<Tag> player(PreparedCohortService.Player player);
        /** The command source's display name, including any rank prefix. */
        default Optional<Tag> sender(PreparedCohortService.Player player){return player(player);}
    }

    /** Resolve selectors using the same live names used for command presentation. */
    public static Resolver selectors(Names names) {
        Objects.requireNonNull(names);
        return (text,permission,source,players)->SignedMessageSelectors.resolve(text,permission,source,players,
                player->names.player(player).orElseThrow(()->new IllegalArgumentException("display name unavailable")));
    }

    /** Plain messages need no display override. Decline selector expansion without a resolver. */
    public static final Resolver PLAIN = (text,permission,source,players) -> {
        if(permission>=2 && text.matches("(?s).*@[paresn].*"))
            throw new IllegalArgumentException("message selector resolution unavailable");
        return Optional.empty();
    };

    /**
     * Execute a validated message command on the world owner. Empty means unsupported or no
     * eligible target. The caller supplies live permission, team membership and signed delivery.
     */
    public static Optional<List<byte[]>> execute(AuthenticatedPlayChat.CommandAccepted accepted,
            int permission, PreparedCohortService.Player source, List<PreparedCohortService.Player> players,
            Sender sender, Teams teams, Resolver resolver) throws IOException {
        // This overload is for owners that explicitly have no team or rank decoration.
        Names plain=player->Optional.of(StockChatNames.player(player.id(),player.name(),Optional.empty(),Optional.empty()));
        return execute(accepted,permission,source,players,sender,teams,plain,resolver);
    }

    /** Execute with live display names. Missing names prevent delivery. */
    public static Optional<List<byte[]>> execute(AuthenticatedPlayChat.CommandAccepted accepted,
            int permission, PreparedCohortService.Player source, List<PreparedCohortService.Player> players,
            Sender sender, Teams teams, Names names, Resolver resolver) throws IOException {
        Objects.requireNonNull(accepted); Objects.requireNonNull(source); Objects.requireNonNull(sender);
        Objects.requireNonNull(teams); Objects.requireNonNull(names); Objects.requireNonNull(resolver);
        if(permission<0||permission>4||accepted.arguments().size()!=1)return Optional.empty();
        var named=accepted.arguments().getFirst();
        var message=named.message();
        if(message.signature().isEmpty()||!message.profile().id().equals(source.id()))return Optional.empty();
        String command=accepted.command();
        var tokens=new StockCommandInput(command);
        if(!tokens.more())return Optional.empty();
        String verb=tokens.take();
        String expected;
        String selector=null;
        String prefix=verb+" ";
        switch(verb) {
            case "me" -> expected="action";
            case "say" -> { if(permission<2)return Optional.empty(); expected="message"; }
            case "msg","tell","w" -> {
                if(!tokens.more())return Optional.empty();
                selector=tokens.take();
                if(selector.startsWith("@")&&permission<2)return Optional.empty();
                if(!StockRecipeArguments.validSelector(selector))return Optional.empty();
                prefix+=selector+" ";
                expected="message";
            }
            case "teammsg","tm" -> expected="message";
            default -> { return Optional.empty(); }
        }
        if(!named.name().equals(expected)||!command.startsWith(prefix)||
                !message.content().equals(command.substring(prefix.length()))||message.content().isEmpty())
            return Optional.empty();
        Optional<Tag> shown;
        try { shown=resolver.resolve(message.content(),permission,source,players); }
        catch(IllegalArgumentException unavailable) { return Optional.empty(); }
        var sourceName=names.sender(source);
        if(sourceName.isEmpty())return Optional.empty();
        Tag name=sourceName.orElseThrow();
        if(selector!=null) {
            List<PreparedCohortService.Player> targets;
            try { targets=StockPlayerSelectors.select(selector,source,players); }
            catch(StockPlayerSelectors.UnsupportedOption unsupported) { return Optional.empty(); }
            if(targets.isEmpty())return Optional.empty();
            var targetNames=new java.util.LinkedHashMap<UUID,Tag>();
            for(var target:targets) {
                var display=names.player(target);
                if(display.isEmpty())return Optional.empty();
                targetNames.put(target.id(),display.orElseThrow());
            }
            for(var target:targets) {
                sender.send(message,source.id(),"minecraft:msg_command_outgoing",name,
                        Optional.of(targetNames.get(target.id())),shown);
                sender.send(message,target.id(),"minecraft:msg_command_incoming",name,Optional.empty(),shown);
            }
        } else if(verb.equals("teammsg")||verb.equals("tm")) {
            var team=teams.team(source.id());
            if(team.isEmpty())return Optional.empty();
            var value=team.orElseThrow();
            if(!value.members().contains(source.id()))return Optional.empty();
            for(var member:value.members())
                sender.send(message,member,member.equals(source.id())?"minecraft:team_msg_command_outgoing":"minecraft:team_msg_command_incoming",
                        name,Optional.of(value.displayName()),shown);
        } else {
            String type=verb.equals("me")?"minecraft:emote_command":"minecraft:say_command";
            for(var player:players)sender.send(message,player.id(),type,name,Optional.empty(),shown);
        }
        return Optional.of(List.of());
    }
}
