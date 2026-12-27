Feature: Access to the core under a leave
  A person gives an acting service a leave, and the acting service reads the core as that person
  with a leave token. The instance lists the acting services it admits. A leave token names no
  role, so the core asks the identity provider whether the person is a builder. A leave only
  reads: it opens nothing that changes anything.

  Background:
    Given an instance that lists the acting service "meetings/smith"
    And a builder "Carol"
    And a leave "Carol" gave the acting service "meetings/smith"

  Scenario: a listed acting service reads the core under a builder's leave
    Given a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core answers as it answers "Carol" at the page

  Scenario: an acting service sees the conversations of the person who gave the leave
    Given a leave token under the leave
    And a conversation of "Carol"
    And a builder "Erin"
    And a conversation of "Erin"
    When the acting service "meetings/smith" reads the conversations with the leave token
    Then the core answers with the conversation of "Carol"
    And the core answers with no conversation of "Erin"

  Scenario Outline: a leave opens no call that changes anything
    Given a leave token under the leave
    When the acting service "meetings/smith" <act> with the leave token
    Then the core refuses because a leave only reads

    Examples:
      | act                        |
      | confirms a proposal        |
      | discards a proposal        |
      | cancels a change           |
      | begins a conversation      |
      | asks in a conversation     |

  Scenario: an acting service the instance does not list is refused
    Given a leave "Carol" gave the acting service "meetings/scribe"
    And a leave token under the leave
    When the acting service "meetings/scribe" reads the instance with the leave token
    Then the core refuses because the instance does not list the acting service "meetings/scribe"

  Scenario: an instance that lists no acting service admits no leave
    Given an instance that lists no acting service
    And a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses because the instance does not list the acting service "meetings/smith"

  Scenario: a listed acting service is never taken for an actor
    Given a token for "Carol" that names the actor "meetings/smith"
    When the actor reads the instance with the token
    Then the core refuses because the instance does not list the actor "meetings/smith"

  Scenario: a leave token sent by another service is refused
    Given a leave token under the leave
    When the acting service "meetings/scribe" reads the instance with the leave token
    Then the core refuses as it refuses a person who is not signed in

  Scenario: a leave token that arrives from outside the platform is refused
    Given a leave token under the leave
    When a caller outside the platform reads the instance with the leave token
    Then the core refuses as it refuses a person who is not signed in

  Scenario Outline: a leave token that cannot be verified is refused
    Given a leave token under the leave that <fault>
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses as it refuses a person who is not signed in

    Examples:
      | fault                           |
      | has expired                     |
      | is malformed                    |
      | the platform did not issue      |

  Scenario: a leave given by a person the identity provider does not know is refused
    Given a person "Mallory" another identity provider knows
    And a leave "Mallory" gave the acting service "meetings/smith"
    And a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses because the identity provider does not know "Mallory"

  Scenario: a leave given by a person without the builder role is refused
    Given an application user "Dave"
    And a leave "Dave" gave the acting service "meetings/smith"
    And a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses because "Dave" does not hold the builder role

  Scenario: a withdrawn builder role is refused within five minutes under a leave that still stands
    Given the acting service "meetings/smith" has read the instance under the leave
    And "Carol" no longer holds the builder role
    When 5 minutes have passed
    And the acting service "meetings/smith" reads the instance with a leave token under the leave
    Then the core refuses because "Carol" does not hold the builder role

  Scenario: a person made a builder is admitted within five minutes
    Given an application user "Dave"
    And a leave "Dave" gave the acting service "meetings/smith"
    And the core has refused "Dave" under the leave
    And "Dave" now holds the builder role
    When 5 minutes have passed
    And the acting service "meetings/smith" reads the instance with a leave token under the leave
    Then the core answers as it answers "Dave" at the page

  Scenario: the core refuses a leave when it cannot ask the identity provider
    Given the identity provider does not answer
    And a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses because it could not ask the identity provider

  Scenario: an instance that cannot ask about roles admits no leave
    Given an instance that has no means to ask the identity provider
    And a leave token under the leave
    When the acting service "meetings/smith" reads the instance with the leave token
    Then the core refuses because the instance admits no leave
