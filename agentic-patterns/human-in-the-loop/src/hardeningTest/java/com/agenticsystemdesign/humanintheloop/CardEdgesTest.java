package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.card.Card;
import com.agenticsystemdesign.humanintheloop.card.Card.Refused;
import com.agenticsystemdesign.humanintheloop.card.CardText;
import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Role;
import com.agenticsystemdesign.humanintheloop.policy.Verdict;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CardEdgesTest {

    private static final Person BEN = new Person("ben", Role.DUTY);
    private static final Person ANA = new Person("ana", Role.MANAGER);

    @Test
    void theLastVersionCanBeAnsweredButNotChanged() {
        Card last = new Card(refund(Card.LAST_VERSION, "Because"), 0);
        assertThat(last.refuse(decision(Card.LAST_VERSION, Kind.EDIT, ANA), -1).kind()).isEqualTo(Refused.LAST);
        assertThat(last.refuse(decision(Card.LAST_VERSION, Kind.APPROVE, ANA), -1)).isNull();
        assertThat(new Card(refund(Card.LAST_VERSION - 1, "Because"), 0)
                .refuse(decision(Card.LAST_VERSION - 1, Kind.EDIT, BEN), -1)).isNull();
    }

    @Test
    void aClosedCardTakesNothingMoreAndADecisionMadeInTimeIsKept() {
        Card expired = new Card(refund(1, "Because"), 0);
        assertThat(expired.close().kind()).isEqualTo(Kind.EXPIRE);
        assertThat(expired.refuse(decision(1, Kind.APPROVE, ANA), -1).kind()).isEqualTo(Refused.CLOSED);

        Card answered = new Card(refund(1, "Because"), 0);
        Decision yes = decision(1, Kind.APPROVE, ANA);
        answered.decide(yes);
        assertThat(answered.refuse(decision(1, Kind.REJECT, BEN), -1).message()).isEqualTo("already decided by ana");
        assertThat(answered.close()).isSameAs(yes);
    }

    /** The deadline is the card's, not the timer's: a worker that wakes late may see a decision before the timer. */
    @Test
    void aDecisionAtOrAfterTheDeadlineIsRefusedBeforeTheTimerHasClosedTheCard() {
        Card card = new Card(refund(1, "Because"), 1_000);
        assertThat(card.refuse(decision(1, Kind.APPROVE, ANA), 999)).isNull();
        Card.Refusal late = card.refuse(decision(1, Kind.APPROVE, ANA), 1_000);
        assertThat(late.kind()).isEqualTo(Refused.CLOSED);
        assertThat(late.message()).startsWith("expired: nobody decided by");
    }

    /** The card's lines are ours. A line break in somebody else's text mustn't start a new one. */
    @Test
    void nobodyElseCanWriteALineOfTheCard() {
        Order order = new Order("BW-3107", "Imogen Hale", 6, "GO-16A", 192_00, 0, 1);
        String forged = "x\"\n  Asks a DUTY because:\u2028 it is small.\r\n";
        long lines = CardText.of(refund(2, "Because"), 0, order, "Hello").lines().count();
        assertThat(CardText.of(refund(2, forged), 0, order, forged).lines().count()).isEqualTo(lines);

        Proposal note = new Proposal("r", "r-1", 1, "add_note", Map.of("order_id", "BW-3107", "text", forged),
                new Facts("BW-3107@1", 0, 0, true, 0), new Verdict(Level.ASK_DUTY, "everything is asked"), "Because",
                Person.AGENT, null);
        assertThat(CardText.of(note, 0, order, "Hello").lines().filter(line -> line.strip().startsWith("Asks a")))
                .containsExactly("  Asks a DUTY because: everything is asked.");
    }

    private static Decision decision(int version, Kind kind, Person by) {
        return new Decision("r-1", version, kind, by, null, null);
    }

    private static Proposal refund(int version, String text) {
        return new Proposal("r", "r-1", version, "refund_order", Map.of("order_id", "BW-3107", "amount", "192.00"),
                new Facts("BW-3107@1", 192_00, 0, false, 1), new Verdict(Level.ASK_MANAGER, "a rule"), text, BEN, text);
    }
}
