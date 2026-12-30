import dev.langchain4j.agentic.*; import dev.langchain4j.agentic.scope.*; import dev.langchain4j.agentic.agent.*; import dev.langchain4j.service.*; import dev.langchain4j.agent.tool.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.model.ollama.*;
import java.util.*; import java.net.*; import java.time.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class RoutesAndTools {
  public enum R { CLASS, ROOM, INFO } public record Candidates(List<R> candidates){}
  public interface Router { @UserMessage("route {{message}}") @Agent(outputKey="candidates") Candidates route(@V("message") String message); }
  public interface H { @UserMessage("HANDLE {{message}}") @Agent(outputKey="reply") String handle(@V("message") String message); }
  public interface Desk { @Agent String ask(@V("message") String message); }
  static class Tools { final String kind; final List<String> did; Tools(String k,List<String> d){kind=k;did=d;} @Tool("Cancel one booking") String cancel(@P("The booking reference") String ref){ did.add(kind+":"+ref); return "Cancelled "+ref; } }
  static Desk desk(ChatModel m,List<String> did,boolean contains,boolean question){ var cls=AgenticServices.agentBuilder(H.class).name("cls").chatModel(m).tools(new Tools("CLASS",did)).build(); var room=AgenticServices.agentBuilder(H.class).name("room").chatModel(m).tools(new Tools("ROOM",did)).build();
    java.util.function.BiPredicate<AgenticScope,R> on=(s,r)->{ List<R> c=((Candidates)s.readState("candidates")).candidates(); return contains? c.contains(r): c.size()==1&&c.contains(r); };
    var cond=AgenticServices.conditionalBuilder().subAgents(s->on.test(s,R.CLASS),cls).subAgents(s->on.test(s,R.ROOM),room);
    if(question) cond.subAgents(s->((Candidates)s.readState("candidates")).candidates().size()!=1, AgenticServices.nonAiAgentBuilder(s->"QUESTION: which of "+((Candidates)s.readState("candidates")).candidates()+"?").name("question").outputKey("reply").build());
    return AgenticServices.sequenceBuilder(Desk.class).subAgents(AgenticServices.agentBuilder(Router.class).chatModel(m).build(),cond.build()).outputKey("reply").build(); }
  static String tool(String name,String args){ return "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\""+name+"\",\"arguments\":"+args+"}}]},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":100,\"eval_count\":10}"; }
  public static void main(String[] a) throws Exception {
    String[] cand={"[\"CLASS\",\"ROOM\"]"}; String[] call={tool("cancel","{\"ref\":\"X\"}")};
    try(Stub s=new Stub(b->b.contains("route ")?Stub.ok("{\"candidates\":"+cand[0]+"}"): b.contains("\"role\" : \"tool\"")?Stub.ok("done"): new Stub.R(200,call[0],0))){
      ChatModel m=Parallel.m(s,Duration.ofSeconds(2)); List<String> did=new CopyOnWriteArrayList<>();
      Parallel.run("two fit, condition = contains(route)",s,()->desk(m,did,true,false).ask("m")+" did "+did); did.clear();
      Parallel.run("two fit, exactly one, question agent",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      Parallel.run("two fit, exactly one, NO question agent",s,()->desk(m,did,false,false).ask("m")+" did "+did); did.clear();
      cand[0]="[\"ROOM\"]"; Parallel.run("one fits",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear(); 
      cand[0]="[\"ROOM\",\"ROOM\"]"; Parallel.run("same twice",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      cand[0]="[\"SPA\"]"; Parallel.run("a route that doesn't exist",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      cand[0]="null"; Parallel.run("candidates null",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      cand[0]="[\"ROOM\"]"; call[0]=tool("cancel_class","{\"ref\":\"X\"}"); Parallel.run("a tool that isn't there",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      call[0]=tool("cancel","{}"); Parallel.run("argument missing",s,()->desk(m,did,false,true).ask("m")+" did "+did); did.clear();
      s.f=b->b.contains("route ")?Stub.ok("{\"candidates\":[\"ROOM\"]}"):new Stub.R(200,tool("cancel","{\"ref\":\"X\"}"),0); Parallel.run("a model that calls the tool forever",s,()->desk(m,did,false,true).ask("m")+" did "+did.size()); System.out.println("   did "+did.size());
    }
    System.out.println("== queued branch and shutdownNow"); try(Stub s=new Stub(b->Stub.ok("{\"clauses\":[]}","stop",1000))){ ExecutorService one=Executors.newFixedThreadPool(1); Thread w=Thread.ofPlatform().daemon().start(()->Parallel.run("pool of 1, shut down after 300 ms",s,()->Parallel.reviews(Parallel.m(s,Duration.ofSeconds(3)),one,true).all(Parallel.FIVE,"p"))); Thread.sleep(300); one.shutdownNow(); w.join(6000); System.out.println("  returned within 6 s: "+!w.isAlive()); }
    System.out.println("== interrupted caller: do the branches go on?"); try(Stub s=new Stub(b->Stub.ok("{\"clauses\":[]}","stop",1500))){ Metered me=new Metered(Parallel.m(s,Duration.ofSeconds(3)),1,9); Thread w=Thread.ofPlatform().start(()->Parallel.run("interrupt after 200 ms",s,()->Parallel.reviews(me,null,true).all(Parallel.FIVE,"p"))); Thread.sleep(200); w.interrupt(); w.join(); Thread.sleep(2500); System.out.println("  "+me.trace); }
    System.out.println("== does a timed-out call hang up?"); ServerSocket ss=new ServerSocket(0,5,InetAddress.getByName("127.0.0.1")); long t0=System.nanoTime(); Thread sv=Thread.ofVirtual().start(()->{ try(Socket k=ss.accept()){ while(k.getInputStream().read()!=-1); }catch(Exception e){} System.out.println("  server saw the hang-up after "+(System.nanoTime()-t0)/1000000+" ms"); });
    try{ OllamaChatModel.builder().baseUrl("http://127.0.0.1:"+ss.getLocalPort()).modelName("m").timeout(Duration.ofSeconds(1)).maxRetries(0).build().chat("x"); }catch(Exception e){ System.out.println("  "+e); } sv.join(3000); System.out.println("  server still waiting: "+sv.isAlive());
    System.exit(0);
  }
}
