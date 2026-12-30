package com.agenticsystemdesign.codeexecution.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.tools.Tool.Format;
import com.agenticsystemdesign.codeexecution.tools.Tool.Parameter;
import java.util.List;
import org.junit.jupiter.api.Test;

class FunctionsTest {

    @Test
    void oneDefinitionGivesTheTextAndTheFunction() {
        assertThat(Functions.python(Shop.TOOLS)).isEqualTo("""
                def list_deliveries(first_day, last_day):
                    return call_tool("list_deliveries", {"first_day": first_day, "last_day": last_day})

                def get_customer(customer):
                    return call_tool("get_customer", {"customer": customer})
                """);
        assertThat(Functions.shown(Shop.TOOLS))
                .startsWith("def list_deliveries(first_day: str, last_day: str) -> list[dict]:\n    \"\"\"The van's app: ")
                .contains("\n\ndef get_customer(customer: str) -> dict:\n    \"\"\"The customers' book: ");
    }

    /** Whatever a description holds, it can't end up in the code that runs. */
    @Test
    void aDescriptionIsTextAndANameIsAName() {
        String nasty = "Says \"\"\"hello\"\"\"\\\nimport os % s %d";
        List<Tool> tools = List.of(new Tool("nasty", List.of(), "dict", nasty, given -> nasty));
        assertThat(Functions.python(tools)).isEqualTo("def nasty():\n    return call_tool(\"nasty\", {})\n");
        assertThat(Functions.shown(tools)).contains(nasty);

        for (String name : new String[] {"a b", "a\"", "", "a()", "a\n"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new Tool(name, List.of(), "dict", "", given -> name));
            assertThatIllegalArgumentException().isThrownBy(() -> new Tool("fine",
                    List.of(new Parameter(name, Format.DAY)), "dict", "", given -> name));
        }
    }
}
