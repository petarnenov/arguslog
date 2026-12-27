package org.arguslog.api.alerts.userrouting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.alerts.application.port.AlertDestinationRepository;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService.UnknownDestinationException;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UserAlertRoutingServiceTest {

  private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final long ORG = 1;
  private static final long DESTINATION = 5;

  @Mock UserAlertRoutingRepository routing;
  @Mock AlertDestinationRepository destinations;

  @Test
  void listsOnlyTheRowsOfTheUserInTheOrganization() {
    when(routing.listForUser(ORG, USER)).thenReturn(List.of(override()));

    assertThat(service().listMine(ORG, USER)).containsExactly(override());
  }

  @Test
  void createStoresTheOverrideOfADestinationOfTheOrganization() {
    destinationExists();
    when(routing.upsert(ORG, USER, 101L, DESTINATION, Mode.REPLACE)).thenReturn(override());

    assertThat(service().create(ORG, USER, 101L, DESTINATION, Mode.REPLACE)).isEqualTo(override());
  }

  @Test
  void createRefusesADestinationOfAnotherOrganization() {
    when(destinations.find(ORG, DESTINATION)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service().create(ORG, USER, null, DESTINATION, Mode.ADDITIVE))
        .isInstanceOf(UnknownDestinationException.class)
        .hasMessage("destination 5 not found in this organization");
    verifyNoInteractions(routing);
  }

  @Test
  void updateChangesTheOverrideOfADestinationOfTheOrganization() {
    destinationExists();
    when(routing.update(ORG, USER, 9L, null, DESTINATION, Mode.ADDITIVE))
        .thenReturn(Optional.of(override()));

    assertThat(service().update(ORG, USER, 9L, null, DESTINATION, Mode.ADDITIVE))
        .contains(override());
  }

  @Test
  void updateRefusesADestinationOfAnotherOrganization() {
    when(destinations.find(ORG, DESTINATION)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service().update(ORG, USER, 9L, null, DESTINATION, Mode.ADDITIVE))
        .isInstanceOf(UnknownDestinationException.class);
    verifyNoInteractions(routing);
  }

  @Test
  void deleteIsScopedToOrganizationAndUser() {
    when(routing.delete(ORG, USER, 9L)).thenReturn(true);

    assertThat(service().delete(ORG, USER, 9L)).isTrue();
    verify(routing).delete(ORG, USER, 9L);
  }

  private UserAlertRoutingService service() {
    return new UserAlertRoutingService(routing, destinations);
  }

  private void destinationExists() {
    when(destinations.find(ORG, DESTINATION))
        .thenReturn(
            Optional.of(
                new AlertDestination(
                    DESTINATION, ORG, DestinationKind.SLACK, "dm", "{}", Instant.EPOCH)));
  }

  private static UserAlertRoutingOverride override() {
    return new UserAlertRoutingOverride(
        9, ORG, USER, 101L, DESTINATION, Mode.REPLACE, Instant.EPOCH);
  }
}
