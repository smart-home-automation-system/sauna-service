package cloud.cholewa.sauna.registry;

import cloud.cholewa.home.model.HouseholdProfile;
import cloud.cholewa.home.model.MemberRole;
import cloud.cholewa.sauna.error.RegistryUnavailableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

//HAS-593: the member who ends a session is a switched-on member of the household, whatever the role - the backend blocks
//nothing by it (owner, 2026-11-27)
class HouseholdMembersTest {

    private final HouseholdProfilesClient profilesClient = mock(HouseholdProfilesClient.class);
    private final HouseholdMembers sut = new HouseholdMembers(profilesClient);

    @Test
    void should_answer_the_name_as_the_registry_spells_it() {
        when(profilesClient.getProfiles()).thenReturn(Mono.just(List.of(
            profile("Jan", MemberRole.RESIDENT), profile("Anna", MemberRole.ADMIN))));

        sut.known("anna").as(StepVerifier::create).expectNext("Anna").verifyComplete();
    }

    @Test
    void should_not_judge_the_role_of_a_member() {
        when(profilesClient.getProfiles()).thenReturn(Mono.just(List.of(profile("Jan", MemberRole.RESIDENT))));

        sut.known("Jan").as(StepVerifier::create).expectNext("Jan").verifyComplete();
    }

    @Test
    void should_refuse_an_unknown_member() {
        when(profilesClient.getProfiles()).thenReturn(Mono.just(List.of(profile("Anna", MemberRole.ADMIN))));

        sut.known("Ola").as(StepVerifier::create).verifyError(UnknownMemberException.class);
    }

    @Test
    void should_refuse_when_the_profiles_cannot_be_read() {
        when(profilesClient.getProfiles())
            .thenReturn(Mono.error(new RegistryCallException("database-service answered 503")));

        sut.known("Anna").as(StepVerifier::create).verifyError(RegistryUnavailableException.class);
    }

    private static HouseholdProfile profile(final String name, final MemberRole role) {
        return new HouseholdProfile().name(name).role(role);
    }
}
