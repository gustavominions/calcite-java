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
    public record Response(int id,int start,int length,List<String> suggestions,java.util.Map<Integer,String> tooltipKeys) {
        public Response(int id,int start,int length,List<String> suggestions){this(id,start,length,suggestions,java.util.Map.of());}
        public Response {
            suggestions=List.copyOf(suggestions);
            tooltipKeys=java.util.Map.copyOf(tooltipKeys);
            for(var entry:tooltipKeys.entrySet())
                if(entry.getKey()<0||entry.getKey()>=suggestions.size()||!entry.getValue().matches("[a-zA-Z0-9_.]{1,128}"))
                    throw new IllegalArgumentException("invalid native suggestion tooltip");
            if(start<0||length<0||start>32500||length>32500-start||suggestions.size()>MAX_SUGGESTIONS)
                throw new IllegalArgumentException("invalid suggestion range or count");
        }
        public byte[] encode() {
            var writer=new PacketWriter().varInt(RESPONSE).varInt(id).varInt(start).varInt(length).varInt(suggestions.size());
            for(int i=0;i<suggestions.size();i++){
                String tooltip=tooltipKeys.get(i);
                writer.string(suggestions.get(i),32767).bool(tooltip!=null);
                if(tooltip!=null)try{
                    writer.raw(NbtCodec.writeNetwork(new TranslatableText(tooltip).toNbt()));
                }catch(java.io.IOException impossible){throw new IllegalStateException("native suggestion tooltip",impossible);}
            }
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
