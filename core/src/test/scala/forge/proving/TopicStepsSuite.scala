package forge.proving

import ankka.agent.Json
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.utility.DockerImageName

import java.time.Duration

/** Topic steps against a real broker: what is published is found, only on the proving copy's prefix. */
class TopicStepsSuite extends munit.FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(3, "minutes")

  private val kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.9.1"))

  override def beforeAll(): Unit = kafka.start()
  override def afterAll(): Unit  = kafka.stop()

  test("a message the core publishes is found by its content, on the prefixed topic only") {
    val proving = new TopicSteps(kafka.getBootstrapServers, "proving.1.")
    val since   = System.currentTimeMillis()
    assertEquals(proving.publish("deliveries", "r1-widget", Json.obj("item" -> Json.str("r1-widget"), "quantity" -> Json.num(3)), "r1"), Right(()))
    val found = proving.find("deliveries", Json.obj("item" -> Json.str("r1-widget")), since, Duration.ofSeconds(20))
    assertEquals(found.map(_("quantity")), Right(Some(Json.num(3))))
    val running = new TopicSteps(kafka.getBootstrapServers, "")
    assert(running.find("deliveries", Json.obj("item" -> Json.str("r1-widget")), since, Duration.ofSeconds(3)).isLeft,
      "the running application's topic of the same name is a different topic")
  }

  test("a message that never comes is a failure naming the topic") {
    val proving = new TopicSteps(kafka.getBootstrapServers, "proving.1.")
    proving.publish("other", "k", Json.obj("x" -> Json.num(1)), "r2"): Unit
    val missing = proving.find("other", Json.obj("x" -> Json.num(2)), System.currentTimeMillis() - 60000, Duration.ofSeconds(3))
    assert(missing.left.exists(_.contains("proving.1.other")), missing.toString)
  }
