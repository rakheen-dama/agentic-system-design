package com.agenticsystemdesign.parallelization.vote;
import com.agenticsystemdesign.parallelization.fanout.*; import com.agenticsystemdesign.parallelization.review.*; import com.agenticsystemdesign.parallelization.gateway.*; import com.agenticsystemdesign.parallelization.run.*;
import com.fasterxml.jackson.annotation.JsonProperty; import dev.langchain4j.agentic.*; import dev.langchain4j.agentic.scope.*; import dev.langchain4j.agentic.agent.ErrorRecoveryResult; import dev.langchain4j.service.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.model.chat.request.*; import dev.langchain4j.model.ollama.OllamaChatModel;
import java.time.*; import java.util.*; import java.util.concurrent.*; import java.util.stream.*;
public class LiveParallel {
  static final String SYS="""
            You review one section of a contract for Pellworth Teas, the customer. Look for one kind of problem only: a term that
            lets Quayside act against Pellworth's interest while Pellworth can't prevent it, or that gives Quayside a right and
            Pellworth a clearly worse one.
            A term that binds both sides equally, or that puts a duty on Quayside, is not a problem. Don't suggest improvements and
            don't mention what the section leaves out. Most sections have no problem: then return an empty list.
            For each problem give the clause number, one short sentence, and a severity.""";
  public enum Sev { HIGH, MEDIUM, LOW } public record Found(@JsonProperty(required=true) String clause,@JsonProperty(required=true) String problem,@JsonProperty(required=true) Sev severity){} public record Read(@JsonProperty(required=true) List<Found> findings){}
  public interface Reviewer { @SystemMessage(SYS) @UserMessage("Contract: {{preamble}}\n\n{{section}}") @Agent Read review(@V("section") String section,@V("preamble") String preamble); }
  public enum YN { YES, NO } public record Vote(@JsonProperty(required=true) String reasoning,@JsonProperty(required=true) YN answer){}
  public interface Voter1 { @SystemMessage("Answer a yes/no question about a contract clause. Use only the text given. Reason first in one to three short\nsentences, then answer YES or NO.") @UserMessage("{{clause}}\n\nQuestion: {{question}}") @Agent Vote vote(@V("ballot") String ballot,@V("clause") String clause,@V("question") String q); }
  static OllamaChatModel m(int max,double t){ return OllamaChatModel.builder().baseUrl("http://localhost:11434").modelName("qwen3.5:4b").temperature(t).think(false).numCtx(8192).numPredict(max).timeout(Duration.ofMinutes(1)).maxRetries(0).supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA)).build(); }
  static class Tap implements ChatModel { final ChatModel m; int calls,in,out; Tap(ChatModel m){this.m=m;} public ChatRequestParameters defaultRequestParameters(){return m.defaultRequestParameters();} public Set<Capability> supportedCapabilities(){return m.supportedCapabilities();}
    public dev.langchain4j.model.chat.response.ChatResponse doChat(ChatRequest q){ var r=m.chat(q); synchronized(this){ calls++; in+=r.tokenUsage().inputTokenCount(); out+=r.tokenUsage().outputTokenCount(); } return r; } String bill(){ return "calls %d, read %d, written %d".formatted(calls,in,out); } }
  static String bill(Run run){ int i=0,o=0; for(var e:run.trace()) if(e.kind().equals("MODEL_CALL")){ i+=(int)e.data().getOrDefault("inputTokens",0); o+=(int)e.data().getOrDefault("outputTokens",0); } return "calls %d, read %d, written %d".formatted(run.totals().calls(),i,o); }
  static Object mapper(ChatModel m, Class<?> agent, Executor ex, Map<String,Object> in){ return AgenticServices.parallelMapperBuilder().subAgents(AgenticServices.agentBuilder(agent).chatModel(m).build()).itemsProvider("items").executor(ex).errorHandler(c->ErrorRecoveryResult.result("MISSING "+c.agentName())).outputKey("all").build().invoke(in); }
  public static void main(String[] a) throws Exception {
    ModelGateway gw=new ModelGateway(new com.agenticsystemdesign.parallelization.gateway.OllamaModel(org.springframework.web.client.RestClient.builder(),tools.jackson.databind.json.JsonMapper.builder().build(),"http://localhost:11434","qwen3.5:4b",8192,Duration.ofSeconds(5),Duration.ofMinutes(3)),new Price(0.10,0.50,0.01),8192,new Retry(3,Duration.ofMillis(500),Duration.ofSeconds(8)));
    var json=tools.jackson.databind.json.JsonMapper.builder().build(); Contract c=SectionSplitter.split(Fixtures.contractText()); FanOut fo=new FanOut(BranchFailures::classify); Limits lim=new Limits(3,Duration.ofSeconds(60),Duration.ofSeconds(180)); SectionReviewer sr=new SectionReviewer(json); ExecutorService three=Executors.newFixedThreadPool(3);
    for(int k=0;k<2;k++){ Run run=new Run("r",0.02,15); long t=System.nanoTime(); var r=fo.run(c.sections().stream().map(s->new Branch<>(s.id(),()->sr.review(gw,run,c.preamble(),s))).toList(),lim); System.out.println("review hand "+r.stream().map(x->x instanceof BranchResult.Done<List<Finding>> d?d.value().stream().map(f->f.clause()+" "+f.severity()).toList().toString():x.toString()).toList()+" "+bill(run)+" "+(System.nanoTime()-t)/1000000+" ms");
      Tap tp=new Tap(m(400,0)); t=System.nanoTime(); Object o=mapper(tp,Reviewer.class,three,Map.of("items",c.sections().stream().map(Contract.Section::markdown).toList(),"preamble",c.preamble())); System.out.println("review lc4j "+((List<?>)o).stream().map(x->x instanceof Read q?q.findings().stream().map(f->f.clause()+" "+f.severity()).toList().toString():x.toString()).toList()+" "+tp.bill()+" "+(System.nanoTime()-t)/1000000+" ms"); }
    Question q=Fixtures.question(c,json); Voter v=new Voter(json); List<String> ids=Voter.ids(5);
    for(int k=0;k<2;k++){ Run run=new Run("r",0.02,15); long t=System.nanoTime(); var r=fo.run(v.branches(gw,run,q,ids),lim); System.out.println("votes hand "+r.stream().map(x->x instanceof BranchResult.Done<Voter.Ballot> d?(d.value().yes()?"YES":"NO"):"-").toList()+" "+bill(run)+" "+(System.nanoTime()-t)/1000000+" ms");
      Tap tp=new Tap(m(250,0.8)); t=System.nanoTime(); Object o=mapper(tp,Voter1.class,three,Map.of("items",ids,"clause",q.clauseText(),"question",q.question())); System.out.println("votes lc4j "+((List<?>)o).stream().map(x->x instanceof Vote z?z.answer().toString():x.toString()).toList()+" "+tp.bill()+" "+(System.nanoTime()-t)/1000000+" ms"); }
    System.exit(0);
  }
}
