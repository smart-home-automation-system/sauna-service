package cloud.cholewa.sauna.registry;

import cloud.cholewa.home.model.HouseholdProfile;
import cloud.cholewa.sauna.error.RegistryUnavailableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

//The member who presses a button of the Sauna view, found among the household profiles of database-service (HAS-593):
//answers the name as the registry spells it - the case of the request does not matter, as the registry keeps names
//unique ignoring it. 400 UNKNOWN_MEMBER for a name no switched-on member has, 503 REGISTRY_UNAVAILABLE when the profiles
//cannot be read. A trace of who pressed, never a check of a role or a permission (owner, 2026-11-27): who sees the Sauna
//view is the dashboard's to decide - the administrator (owner, 2026-12-08)
@Component
@RequiredArgsConstructor
public class HouseholdMembers {

    private final HouseholdProfilesClient profilesClient;

    public Mono<String> known(final String member) {
        return profilesClient.getProfiles()
            .onErrorMap(failure -> new RegistryUnavailableException())
            .flatMap(profiles -> Mono.justOrEmpty(named(profiles, member)))
            .switchIfEmpty(Mono.error(() -> new UnknownMemberException(member)))
            .map(HouseholdProfile::getName);
    }

    //the name is required by the schema of the profile (@Nonnull of the SDK)
    private static Optional<HouseholdProfile> named(final List<HouseholdProfile> profiles, final String member) {
        final String wanted = member.toUpperCase(Locale.ROOT);
        return profiles.stream()
            .filter(profile -> profile.getName().toUpperCase(Locale.ROOT).equals(wanted))
            .findFirst();
    }
}
