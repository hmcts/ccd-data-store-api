@F-131A @crud
Feature: F-131A: V2 event submission after permission revocation

  Background: Start event1 through V2 with a temporary case role
    Given an appropriate test context as detailed in the test data source
    And a user [submitting as the master caseworker]
    And a case that has just been created as in [F-131_CreateCase],
    And a successful call [to grant CREATE on event1] as in [F-131A_Grant]
    And a successful call [to create a token for event creation] as in [F-131A_StartV2]

  @S-131A.1
  Scenario: V2 denies submission after the temporary role is revoked
    Given a successful call [to revoke CREATE on event1] as in [F-131A_Revoke]
    When a request is prepared with appropriate values,
    And the request [attempts to create an event for the previously created case]
    And it is submitted to call the [create event] operation of [CCD Data Store],
    Then a negative response is received
    And the response has all other details as expected.

  @S-131A.2
  Scenario: V2 accepts the same submission while the temporary role remains assigned
    When a request is prepared with appropriate values,
    And the request [attempts to create an event for the previously created case]
    And it is submitted to call the [create event] operation of [CCD Data Store],
    Then a positive response is received
    And the response has all other details as expected.
    And a successful call [to revoke CREATE on event1] as in [F-131A_Revoke]
