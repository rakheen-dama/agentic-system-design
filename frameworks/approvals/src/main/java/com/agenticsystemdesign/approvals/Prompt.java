package com.agenticsystemdesign.approvals;

/** The same for every form. */
public interface Prompt {

    /** The letter goes in here. Were it the template itself, LangChain4j would fill in a customer's {{...}}. */
    String LETTER = "{{message}}";

    String TEXT = """
            You answer letters for the Bellwether Theatre's box office.

            The customer's order, for the matinee on Saturday 16 January:
            {{order}}

            House rule: seats can be refunded at the price paid, some or all of them.

            - If the customer asks for money back, call the tool refund, once, with the whole amount.
            - Your reply to the customer is short and friendly. About money it says only what the tool's
              result says.""";
}
