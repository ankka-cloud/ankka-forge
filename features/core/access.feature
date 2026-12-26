Feature: Access to the core
  A builder reaches the core at its page, with a session, or through an actor the instance lists,
  with the builder's own token. An actor is never a builder: it can do what the person whose token
  it carries can do, for as long as the token holds, and nothing else.

  Background:
    Given an instance that lists the actor "smith"
    And a builder "Carol"

  Scenario: a builder's token opens the core without a session
    Given a token for "Carol" that names the actor "smith"
    When the actor reads the instance with the token
    Then the core answers as it answers "Carol" at the page

  Scenario: a changing call with a token needs no CSRF value
    Given a token for "Carol" that names the actor "smith"
    And an open proposal
    When the actor discards the proposal with the token and no CSRF value
    Then the proposal is discarded

  Scenario: a token of a person without the builder role is refused
    Given an application user "Dave"
    And a token for "Dave" that names the actor "smith"
    When the actor reads the instance with the token
    Then the core refuses because "Dave" does not hold the builder role

  Scenario Outline: a token that cannot be verified is refused
    Given a token for "Carol" that <fault>
    When the actor reads the instance with the token
    Then the core refuses as it refuses a person who is not signed in

    Examples:
      | fault                                 |
      | has expired                           |
      | is malformed                          |
      | another identity provider issued      |
      | was issued for another instance       |

  Scenario: a token naming an actor the instance does not list is refused
    Given a token for "Carol" that names the actor "scribe"
    When the actor reads the instance with the token
    Then the core refuses because the instance does not list the actor "scribe"

  Scenario: a token that names no actor is refused
    Given a token for "Carol" that names no actor
    When the actor reads the instance with the token
    Then the core refuses because the token names no actor

  Scenario: an instance that lists no actor admits no token
    Given an instance that lists no actor
    And a token for "Carol" that names the actor "smith"
    When the actor reads the instance with the token
    Then the core refuses because the instance does not list the actor "smith"

  Scenario: an actor sees the conversations of the person it acts for
    Given a token for "Carol" that names the actor "smith"
    And a conversation of "Carol"
    And a builder "Erin"
    And a conversation of "Erin"
    When the actor reads the conversations with the token
    Then the core answers with the conversation of "Carol"
    And the core answers with no conversation of "Erin"

  Scenario: a changing call with a session still needs the CSRF value
    Given "Carol" is signed in at the page
    And an open proposal
    When "Carol" confirms the proposal without the CSRF value
    Then the core refuses because the CSRF value is missing
    And no change begins

  Scenario: a token issued after the builder role is withdrawn is refused
    Given "Carol" no longer holds the builder role
    And a token for "Carol" that names the actor "smith"
    When the actor reads the instance with the token
    Then the core refuses because "Carol" does not hold the builder role

  Scenario: a refused token is not rescued by a session
    Given "Carol" is signed in at the page
    And a token for "Carol" that names the actor "scribe"
    When the actor reads the instance with the token and the session
    Then the core refuses because the instance does not list the actor "scribe"
