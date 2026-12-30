package com.agenticsystemdesign.codeexecution.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReplyTest {

    @Test
    void aReplyThatSaysItCannotTellIsFoundInEveryForm() {
        for (String said : new String[] {"Can't tell: no.", "Can’t tell: no.", "# Can't tell: no.", "-- Can't tell: no.",
                "```python\n# Fields: x = no field\nCan't tell: no.\n```"}) {
            assertThat(new Reply(said, true).cantTell()).as(said).endsWith("tell: no.");
        }
        assertThat(cantTell("-- Fields: driver = No field, late = late, colour =no field"))
                .isEqualTo("Can't tell: nothing here holds \"driver\" or \"colour\"");
        assertThat(cantTell("# Fields: late = late, March = week\nprint(\"Can't tell: x\")")).isNull();
    }

    private static String cantTell(String code) {
        return new Reply("```python\n" + code + "\n```", true).cantTell();
    }

    @Test
    void aProgramIsTheFirstBlockOrAllOfTheText() {
        assertThat(new Reply("Here:\r\n```python\r\na = 1\rb = 2\r\n```\nDone.", true).code()).contains("a = 1\nb = 2");
        assertThat(new Reply("```\na\n```\n```python\nb\n```", true).code()).as("the first one").contains("a");
        assertThat(new Reply("# Fields: late = late\nprint(1)\n", true).code()).as("as qwen3.5:4b writes it")
                .contains("# Fields: late = late\nprint(1)");
        assertThat(new Reply(" \n", true).code()).isEmpty();
        assertThat(new Reply("print(1)", false).code()).isEmpty();
        assertThat(new Reply("```python\n```", true).code()).isEmpty();
        assertThat(new Reply("```python\na\n```", false).code()).as("cut off at its limit").isEmpty();
    }

    @Test
    void anErrorCountsOnlyIfItIsOnOurList() {
        assertThat(ErrorKind.inOurWords("gaierror")).isEqualTo("gaierror: no files and no network");
        assertThat(ErrorKind.inOurWords("Hal Hurst")).isEqualTo("an error that isn't on our list");
        assertThat(ErrorKind.inOurWords("KeyError\nHal Hurst")).isEqualTo("an error that isn't on our list");
    }
}
