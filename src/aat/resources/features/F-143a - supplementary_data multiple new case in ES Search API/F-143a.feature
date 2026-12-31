@F-143a @elasticsearch
Feature: F-143a Additional new cases supplementary data property returned by ES Search APIs

  Background: Load test data for the scenario

    Given an appropriate test context as detailed in the test data source
    And a case that has just been created as in [F-143a_CreateCasePreRequisiteCaseworker_Multiple_Orgs]
    And a successful call [to add supplementary data for the case] as in [F-143a_Add_Supplementary_Data_Multiple_Orgs]
    And a user with [a valid profile]

  @S-143a.1 #AC01
  Scenario: external search api returns multiple new case orgs supplementary data by default
    Given the request [is configured to search for the previously created case],
    And the request [requests a subsection of the supplementary data]
    And a request is prepared with appropriate values,
    When it polls the [External Elastic Search Endpoint] operation of [CCD Data Store Elastic Search API] for up to [5] seconds [to allow for Logstash to index the supplementary data]
    Then the response [contains the previously created case],
    Then the response [contains supplementary data],
    Then the response [contains the specified sub section of new_case of supplementary data],
    And the response has all other details as expected.

  @S-143a.2 #AC04
  Scenario: internal search api returns multiple new case orgs supplementary data by default
    Given the request [is configured to search for the previously created case],
    And the request [is configured to request supplementary_data]
    And a request is prepared with appropriate values,
    When it polls the [Internal Elastic Search Endpoint] operation of [CCD Data Store Elastic Search API] for up to [5] seconds [to allow for Logstash to index the supplementary data]
    Then the response [contains the previously created case],
    Then the response [contains supplementary data],
    And the response has all other details as expected.
