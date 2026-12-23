package lane.marrow.member;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Everyone the society knows. */
public class MemberRegister {

    private final Map<String, Member> members = new LinkedHashMap<>();

    public void add(Member member) {
        members.put(member.id(), member);
    }

    /** The member, or empty if nobody has that id. */
    public Optional<Member> find(String id) {
        return Optional.ofNullable(members.get(id));
    }
}
