Feature: Following a change's steps
  A follower holds one stream of one change open and receives each step as it is recorded, each
  stage the change reaches, and the outcome when it ends. A change can also be read by asking
  again, as the page does.

  Background:
    Given an instance that lists the actor "smith"
    And a builder "Carol"
    And a token for "Carol" that names the actor "smith"
    And a change in progress

  Scenario: a follower receives each step as it is recorded
    Given a follower of the change
    When the change records a step
    Then the follower receives the step

  Scenario: a follower receives each stage the change reaches
    Given a follower of the change
    When the change reaches the stage "proving"
    Then the follower receives the stage "proving"

  Scenario: a follower that names a step receives only the steps after it
    Given the change has recorded 5 steps
    When a follower follows the change after step 3
    Then the follower receives step 4
    And the follower receives step 5
    And the follower receives no step before step 4

  Scenario: a follower that names a step not yet recorded waits for the steps after it
    Given the change has recorded 5 steps
    And a follower of the change after step 9
    When the change records step 6
    Then the follower receives no step

  Scenario: the stream ends with the outcome when the change ends
    Given a follower of the change
    When the change ends as "done"
    Then the follower receives the outcome "done"
    And the stream ends

  Scenario: following a change that has ended gives its steps and ends
    Given the change has recorded 5 steps
    And the change has ended as "failed"
    When a follower follows the change
    Then the follower receives 5 steps
    And the follower receives the outcome "failed"
    And the stream ends

  Scenario: following a change that does not exist is refused
    When a follower follows the change "c-none"
    Then the core refuses because there is no such change

  Scenario: a builder follows a change by session or by token
    Given "Carol" is signed in at the page
    When "Carol" follows the change at the page
    And the actor follows the change with the token
    And the change records a step
    Then "Carol" receives the step
    And the actor receives the step

  Scenario: a person without the builder role does not follow a change
    Given an application user "Dave"
    And "Dave" is signed in at the page
    When "Dave" follows the change at the page
    Then the core refuses because "Dave" does not hold the builder role

  Scenario: a stream ends when its token expires
    Given the actor follows the change with the token
    When the token expires
    Then the stream ends

  Scenario: a quiet stream shows it is still open
    Given a follower of the change
    When the change records no step for 15 seconds
    Then the follower receives a sign that the stream is open

  Scenario: a change can still be read by asking again
    Given "Carol" is signed in at the page
    And the change has recorded 5 steps
    When "Carol" reads the change after step 3 at the page
    Then the core answers with step 4
    And the core answers with step 5

  Scenario: an acting service follows a change under a leave
    Given an instance that lists the acting service "meetings/smith"
    And a leave "Carol" gave the acting service "meetings/smith"
    And a leave token under the leave
    When the acting service "meetings/smith" follows the change with the leave token
    And the change records a step
    Then the follower receives the step

  Scenario: a stream opened under a leave ends when its leave token expires
    Given an instance that lists the acting service "meetings/smith"
    And a leave "Carol" gave the acting service "meetings/smith"
    And a follower of the change with a leave token under the leave
    When the leave token expires
    Then the stream ends

  Scenario: an acting service follows a change to its outcome over several leave tokens
    Given an instance that lists the acting service "meetings/smith"
    And a leave "Carol" gave the acting service "meetings/smith"
    And a follower of the change with a leave token under the leave
    And the change has recorded 5 steps
    And the leave token expires
    When the acting service "meetings/smith" follows the change after step 5 with a leave token under the leave
    And the change records step 6
    And the change ends as "done"
    Then the follower receives step 6
    And the follower receives no step before step 6
    And the follower receives the outcome "done"

  Scenario: an acting service that is not listed does not follow a change
    Given a leave "Carol" gave the acting service "meetings/scribe"
    And a leave token under the leave
    When the acting service "meetings/scribe" follows the change with the leave token
    Then the core refuses because the instance does not list the acting service "meetings/scribe"
