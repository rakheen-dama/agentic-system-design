package com.agenticsystemdesign.promptchaining.chain;
import com.agenticsystemdesign.promptchaining.check.*; import com.agenticsystemdesign.promptchaining.check.Outcome.*; import com.agenticsystemdesign.promptchaining.exhibit.*;
import dev.langchain4j.guardrail.*; import dev.langchain4j.model.chat.*; import dev.langchain4j.test.mock.MockChatModel; import java.util.*;
/** The plan's gate as it is printed there, with the framework's own scripted model. */
public class PrintedGate {
  record FactsGate(MakersFile makers) implements OutputGuardrail {
    public OutputGuardrailResult validate(OutputGuardrailRequest request) {
        var exhibit = (Exhibit) request.requestParams().variables().get("exhibit");
        return switch (CheckedFacts.check(exhibit, makers, request.responseFromLLM().aiMessage().text())) {
            case Passed<CheckedFacts>(var facts) -> successWithResult(facts);
            case NoAnswer<CheckedFacts>(var why) -> fatal(why);
            case Refused<CheckedFacts>(var problems) -> reprompt(String.join("; ", problems), FactsPrompt.repair(problems));
        };
    }
  }
  public static void main(String[] a){ MakersFile mk=new MakersFile(); Exhibit x=new Exhibits().find("compass").orElseThrow(); String T="{\"maker\":\"Thomas Varrick\",\"made_year\":1866}",E=T.replace("Thomas","Edith"),N=T.replace("Thomas Varrick","NOT_LISTED");
    for(String[] s: new String[][]{{T,E},{T,T},{N},{"not json",E}}){ var m=MockChatModel.thatResponds(s[0]); for(int i=1;i<s.length;i++) m=m.thenResponds(s[i]); m=m.withSupportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA); String r; try{ r=((CheckedFacts)LiveChain.gated(m,new FactsGate(mk)).invoke(Map.of("question","q","exhibit",x,"factsSettings",LiveChain.factsSettings(x,mk)))).sheet().toString(); }catch(Exception e){ Throwable t=e; while(t.getCause()!=null) t=t.getCause(); r=t instanceof OutputGuardrailException g? "STOPPED "+g.result().failures().getFirst().message() : t.toString(); } System.out.println(m.requests().size()+" calls -> "+r); } }
}
