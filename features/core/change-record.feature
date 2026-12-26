Feature: The record of who acted
  Every act that records a person also records the actor it was made through, when there was one,
  and the reference the actor gave: the words the person made the act with. An act made at the
  page records the person alone.

  Background:
    Given an instance that lists the actor "smith"
    And a builder "Carol"
    And a token for "Carol" that names the actor "smith"
    And an open proposal

  Scenario: a change confirmed through an actor names the person, the actor and the reference
    When the actor confirms the proposal with the token and the reference "utterance u-41"
    Then the change names "Carol" as who confirmed it
    And the change names the actor "smith"
    And the change names the reference "utterance u-41"

  Scenario: a change confirmed at the page names no actor
    Given "Carol" is signed in at the page
    When "Carol" confirms the proposal at the page
    Then the change names "Carol" as who confirmed it
    And the change names no actor
    And the change names no reference

  Scenario: the actor is taken from the token, never from what the call says
    When the actor confirms the proposal with the token and the reference "utterance u-41", claiming to be the actor "scribe"
    Then the change names the actor "smith"

  Scenario: a reference given without an actor is refused
    Given "Carol" is signed in at the page
    When "Carol" confirms the proposal at the page with the reference "utterance u-41"
    Then the core refuses because a reference needs an actor
    And no change begins

  Scenario: a reference longer than the limit is refused
    When the actor confirms the proposal with the token and a reference of 501 characters
    Then the core refuses because a reference is at most 500 characters
    And no change begins

  Scenario: confirming through an actor without a reference is refused
    When the actor confirms the proposal with the token
    Then the core refuses because an actor needs a reference to confirm
    And no change begins

  Scenario: an actor may discard without a reference
    When the actor discards the proposal with the token
    Then the proposal names the actor "smith"
    And the proposal names no reference

  Scenario: the list of changes shows the actor beside who confirmed
    Given "Carol" is signed in at the page
    And a change confirmed through the actor "smith" with the reference "utterance u-41"
    When "Carol" reads the list of changes at the page
    Then the list names "Carol" as who confirmed the change
    And the list names the actor "smith"
    And the list names the reference "utterance u-41"

  Scenario: confirming twice keeps the first record
    Given "Carol" is signed in at the page
    And a change confirmed through the actor "smith" with the reference "utterance u-41"
    When "Carol" confirms the proposal at the page
    Then the core answers with the same change
    And the change names the actor "smith"
    And the change names the reference "utterance u-41"

  Scenario: a proposal discarded through an actor names the actor and the reference
    When the actor discards the proposal with the token and the reference "utterance u-42"
    Then the proposal names "Carol" as who discarded it
    And the proposal names the actor "smith"
    And the proposal names the reference "utterance u-42"

  Scenario: a change cancelled through an actor names the actor and the reference
    Given a change in progress
    When the actor cancels the change with the token and the reference "utterance u-43"
    Then the change names "Carol" as who cancelled it
    And the change names the actor "smith" as cancelling it
    And the change names the reference "utterance u-43" as cancelling it

  Scenario: a question asked through an actor names the actor and the reference
    Given a conversation of "Carol"
    When the actor asks "How much of widget is reserved?" with the token and the reference "utterance u-44"
    Then the turn names "Carol" as who asked it
    And the turn names the actor "smith"
    And the turn names the reference "utterance u-44"
