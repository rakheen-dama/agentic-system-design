package lane.marrow.member;

import java.util.LinkedHashMap;
import java.util.Map;

/** Everyone the society knows. */
public class MemberRegister {

    private final Map<String, Member> members = new LinkedHashMap<>();

    public void add(Member member) {
        members.put(member.id(), member);
    }

    /** The member, or null if nobody has that id. */
    public Member find(String id) {
        return members.get(id);
    }
}
