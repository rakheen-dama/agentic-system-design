package lane.marrow.waiting;

import java.util.ArrayList;
import java.util.List;
import lane.marrow.member.Member;
import lane.marrow.member.MemberRegister;

/** Members waiting for a plot, longest wait first. */
public class WaitingList {

    private final MemberRegister members;
    private final List<String> ids = new ArrayList<>();

    public WaitingList(MemberRegister members) {
        this.members = members;
    }

    public void join(String memberId) {
        if (members.find(memberId) == null) {
            throw new IllegalArgumentException("unknown member " + memberId);
        }
        ids.add(memberId);
    }

    /** The member's place in the queue, from 0 for the web page; -1 if they aren't waiting. */
    public int position(String memberId) {
        return ids.indexOf(memberId);
    }

    public Member next() {
        return ids.isEmpty() ? null : members.find(ids.getFirst());
    }
}
