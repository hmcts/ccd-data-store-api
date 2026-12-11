@F-1033
Feature: F-1033: Populate case links through migration

  Background: Load test data for the scenario
    Given an appropriate test context as detailed in the test data source

  @S-1033.1
  Scenario: Restore a missing case link for a single case
    Given a user with [an active profile in CCD]
    And a successful call [to create a case] as in [F-1019_CreateCasePreRequisiteCaseworkerBase]
    And a successful call [to create a case with a case link] as in [F-1033_CreateSourceCase]
    And a successful call [to remove the stored case link without changing case data] as in [F-1033_RemoveCaseLinks]
    And a successful call [to verify the stored case link is missing] as in [F-1033_VerifyNoCaseLinks]
    When a request is prepared with appropriate values
    And the request [selects only the case with the missing link]
    And it is submitted to call the [Populate case links] operation of [CCD Data Store]
    Then a positive response is received
    And the response has all other details as expected
    And a successful call [to verify the missing case link has been restored] as in [F-1033_VerifyCaseLinks]
