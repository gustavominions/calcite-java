package calcite.wire;

import java.util.List;

public final class PlayCommandSuggestions {
    public static final int REQUEST=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,"command_suggestion");
    public static final int RESPONSE=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"command_suggestions");
    public static final int MAX_SUGGESTIONS=4096;
    private PlayCommandSuggestions(){}
    public record Request(int id,String command) {
        public byte[] encode(){return new PacketWriter().varInt(REQUEST).varInt(id).string(command,32500).toByteArray();}
    }
    public record Response(int id,int start,int length,List<String> suggestions) {
        public Response {
            suggestions=List.copyOf(suggestions);
            if(start<0||length<0||start>32500||length>32500-start||suggestions.size()>MAX_SUGGESTIONS)
                throw new IllegalArgumentException("invalid suggestion range or count");
        }
        public byte[] encode() {
            var writer=new PacketWriter().varInt(RESPONSE).varInt(id).varInt(start).varInt(length).varInt(suggestions.size());
            for(String suggestion:suggestions)writer.string(suggestion,32767).bool(false);
            return writer.toByteArray();
        }
    }
    public static Request read(byte[] body)throws ProtocolException {
        var reader=new PacketReader(body);
        if(reader.varInt()!=REQUEST)throw new ProtocolException("not a command suggestion request");
        var request=new Request(reader.varInt(),reader.string(32500));
        reader.finish();
        return request;
    }
    public static Response empty(Request request){return new Response(request.id(),request.command().length(),0,List.of());}
}
