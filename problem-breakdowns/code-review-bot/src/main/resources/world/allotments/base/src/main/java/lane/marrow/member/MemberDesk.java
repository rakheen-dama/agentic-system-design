package lane.marrow.member;

/** Changes to members' details. */
public class MemberDesk {

    private final MemberRegister members;

    public MemberDesk(MemberRegister members) {
        this.members = members;
    }

    public void rename(String id, String newName) {
        members.add(new Member(id, newName));
    }
}
