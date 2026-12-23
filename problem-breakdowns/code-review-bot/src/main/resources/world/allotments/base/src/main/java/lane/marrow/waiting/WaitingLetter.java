package lane.marrow.waiting;

import lane.marrow.member.Member;

/** The letter that tells a member where they are in the queue. */
public class WaitingLetter {

    private final WaitingList list;

    public WaitingLetter(WaitingList list) {
        this.list = list;
    }

    public String to(Member member) {
        int position = list.position(member.id());
        return position == 0 ? "Dear " + member.name() + ", you are not on the list."
                : "Dear " + member.name() + ", you are number " + position + ".";
    }
}
