import dev.langchain4j.agentic.*; import dev.langchain4j.agentic.scope.*; import dev.langchain4j.agentic.agent.*; import dev.langchain4j.service.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.model.chat.request.*; import dev.langchain4j.model.chat.response.*; import dev.langchain4j.model.ollama.*; import dev.langchain4j.guardrail.*; import dev.langchain4j.guardrail.config.*; import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.*; import java.time.*; import java.io.*;
public class Failures {
  public record Facts(@JsonProperty(required=true) String maker, @JsonProperty("made_year") Integer madeYear) {}
  public interface Reader { @SystemMessage("SYS") @UserMessage("Notes: {{notes}}") @dev.langchain4j.agentic.Agent(outputKey="facts") Facts read(@V("notes") String notes); }
  public interface Label { @SystemMessage("SYS2") @UserMessage("Write a label for {{facts}}") @dev.langchain4j.agentic.Agent(outputKey="label") String write(@V("facts") Facts facts); }
  public interface Two { @dev.langchain4j.agentic.Agent String go(@V("notes") String notes); }
  static OllamaChatModel.OllamaChatModelBuilder m(Stub s){ return OllamaChatModel.builder().baseUrl(s.url()).modelName("m").temperature(0.0).think(false).numCtx(8192).numPredict(120).timeout(Duration.ofSeconds(3)); }
  static void show(String t, Throwable e){ StringBuilder b=new StringBuilder(); for(Throwable c=e;c!=null;c=c.getCause()) b.append("\n     <- ").append(c.getClass().getName()).append(": ").append(String.valueOf(c.getMessage()).replace("\n","\\n")); System.out.println("  "+t+b); }
  static void h(String s){ System.out.println("\n=== "+s); }
  static void time(Runnable r){ long t=System.nanoTime(); try{ r.run(); } finally { System.out.println("  took "+(System.nanoTime()-t)/1_000_000+" ms"); } }
  public static void main(String[] a) throws Exception {
    String good="{\"maker\":\"T\",\"made_year\":1866}";
    try(Stub s=new Stub(b->Stub.ok(b.contains("SYS2")?"label text":good))){
      h("1a no capability declared: what is sent"); var two=AgenticServices.sequenceBuilder(Two.class).subAgents(AgenticServices.agentBuilder(Reader.class).chatModel(m(s).build()).build(), AgenticServices.agentBuilder(Label.class).chatModel(m(s).build()).build()).outputKey("label").build();
      System.out.println("  result "+two.go("n {{facts}} {{it}}")); s.got.forEach(g->System.out.println("  > "+g)); s.got.clear();
      h("1b RESPONSE_FORMAT_JSON_SCHEMA declared"); var model=m(s).supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA)).build();
      two=AgenticServices.sequenceBuilder(Two.class).subAgents(AgenticServices.agentBuilder(Reader.class).chatModel(model).build(), AgenticServices.agentBuilder(Label.class).chatModel(model).build()).outputKey("label").build(); two.go("n"); s.got.forEach(g->System.out.println("  > "+g)); s.got.clear();
      h("2 malformed answers"); for(String bad: List.of("{\"maker\":\"T\",\"made_ye","I think Thomas.","{}","","{\"maker\":\"T\",\"made_year\":\"abc\"}")){ s.f=b->Stub.ok(b.contains("SYS2")?"L":bad); try{ System.out.println("  ["+bad+"] -> "+two.go("n")); }catch(Exception e){ show("["+bad+"] calls="+s.got.size(),e);} s.got.clear(); }
      h("2b text cut at its limit"); s.f=b->Stub.ok(b.contains("SYS2")?"half a lab":good,"length",0); System.out.println("  -> "+two.go("n")); s.got.clear();
      h("3 guardrail with reprompt; maxRetries 1, 2, default");
      for(Integer r: Arrays.asList(1,2,null)) for(boolean mem: new boolean[]{false,true}){ s.f=b->Stub.ok(b.contains("SYS2")?"L":good);
        OutputGuardrail g=new OutputGuardrail(){ public OutputGuardrailResult validate(OutputGuardrailRequest q){ return reprompt("bad year","WHY: bad year, read again"); } };
        var ab=AgenticServices.agentBuilder(Reader.class).chatModel(model).outputGuardrails(g); if(r!=null) ab.outputGuardrailsConfig(OutputGuardrailsConfig.builder().maxRetries(r).build()); if(mem) ab.chatMemoryProvider(id->dev.langchain4j.memory.chat.MessageWindowChatMemory.withMaxMessages(10));
        two=AgenticServices.sequenceBuilder(Two.class).subAgents(ab.build(), AgenticServices.agentBuilder(Label.class).chatModel(model).build()).outputKey("label").build();
        try{ two.go("n"); }catch(Exception e){ show("maxRetries="+r+" memory="+mem+" calls="+s.got.size(),e);} if(s.got.size()>1) System.out.println("  second request > "+s.got.get(1)); s.got.clear(); }
      h("3b fatal"); { OutputGuardrail g=new OutputGuardrail(){ public OutputGuardrailResult validate(OutputGuardrailRequest q){ return fatal("nobody in the file"); } };
        two=AgenticServices.sequenceBuilder(Two.class).subAgents(AgenticServices.agentBuilder(Reader.class).chatModel(model).outputGuardrails(g).build(), AgenticServices.agentBuilder(Label.class).chatModel(model).build()).outputKey("label").build(); try{ two.go("n"); }catch(Exception e){ show("fatal calls="+s.got.size(),e);} s.got.clear(); }
    }
    h("4 failures, default retries (logs go to stderr)");
    record C(String n,int st,String body){} String key="sk-made-up-123456";
    for(C c: List.of(new C("500",500,"{\"error\":\"boom "+key+"\"}"),new C("401",401,"{\"error\":\"bad key "+key+"\"}"),new C("429",429,"slow "+key),new C("400",400,"no "+key))) try(Stub s=new Stub(b->new Stub.R(c.st,c.body,0))){ long t=System.nanoTime(); try{ AgenticServices.sequenceBuilder(Two.class).subAgents(AgenticServices.agentBuilder(Reader.class).chatModel(m(s).build()).build(), AgenticServices.agentBuilder(Label.class).chatModel(m(s).build()).build()).outputKey("label").build().go("n"); }catch(Exception e){ show(c.n+" calls="+s.got.size()+" ms="+(System.nanoTime()-t)/1000000,e);} }
    h("4b hang, timeout 1 s"); try(Stub s=new Stub(b->Stub.ok("x","stop",8000))){ long t=System.nanoTime(); try{ m(s).timeout(Duration.ofSeconds(1)).build().chat("hi"); }catch(Exception e){ show("timeout calls="+s.got.size()+" ms="+(System.nanoTime()-t)/1000000,e);} }
    h("4c nobody listens; and a URL with a password"); for(String u: List.of("http://127.0.0.1:1","http://user:"+key+"@127.0.0.1:1","http://bad host/"+key)) try{ OllamaChatModel.builder().baseUrl(u).modelName("m").maxRetries(0).build().chat("hi"); }catch(Exception e){ show(u,e);} 
    h("4d Anthropic, made-up keys"); try(Stub s=new Stub(b->new Stub.R(401,"{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key "+key+"\"}}",0))){ for(String k: List.of(key, key+"\n", key+"é")) try{ dev.langchain4j.model.anthropic.AnthropicChatModel.builder().baseUrl(s.url()+"/v1").apiKey(k).modelName("claude-haiku-5-5").maxTokens(10).build().chat("hi"); }catch(Exception e){ show("key len "+k.length()+" calls="+s.got.size(),e);} s.got.forEach(g->System.out.println("  > "+g)); }
  }
}
