package forge.proving

import ankka.agent.Json
import org.apache.kafka.clients.consumer.{ConsumerConfig, KafkaConsumer}
import org.apache.kafka.clients.producer.{KafkaProducer, ProducerConfig, ProducerRecord}
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.{ByteArrayDeserializer, ByteArraySerializer, StringDeserializer, StringSerializer}

import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration
import java.util.{Properties, UUID}
import scala.jdk.CollectionConverters.*

/**
 * The topic steps of an acceptance check (research.md R12): the core publishes a message to one of
 * the proving copy's topics, or finds one the proving copy published. Only the proving copy's
 * topics, which carry its prefix, are ever touched (FR-029a). Messages are CloudEvents in binary
 * mode, as the platform writes and reads them, so the application's consumers read what the core
 * publishes like any other message.
 */
final class TopicSteps(bootstrap: String, prefix: String):

  private def base: Properties =
    val p = new Properties()
    p.put("bootstrap.servers", bootstrap)
    p.put("client.id", s"forge-checks-${UUID.randomUUID().toString.take(8)}")
    p

  def publish(topic: String, key: String, message: Json, run: String): Either[String, Unit] =
    val props = base
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, classOf[StringSerializer].getName)
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, classOf[ByteArraySerializer].getName)
    props.put(ProducerConfig.ACKS_CONFIG, "all")
    val producer = new KafkaProducer[String, Array[Byte]](props)
    try
      val record = new ProducerRecord[String, Array[Byte]](prefix + topic, key, message.render.getBytes(UTF_8))
      val headers = Seq(
        "ce-specversion" -> "1.0",
        "ce-id"          -> UUID.randomUUID().toString,
        "ce-type"        -> "message",
        "ce-source"      -> "forge-checks",
        "ce-subject"     -> key,
        "content-type"   -> "application/json",
        "x-forge-run"    -> run
      )
      headers.foreach((k, v) => record.headers().add(k, v.getBytes(UTF_8)))
      producer.send(record).get(): Unit
      Right(())
    catch case e: Exception => Left(s"could not publish to ${prefix + topic}: ${e.getMessage}")
    finally producer.close(Duration.ofSeconds(5))

  /** A message on `topic`, published since `since`, that includes `includes`. */
  def find(topic: String, includes: Json, since: Long, within: Duration): Either[String, Json] =
    val props = base
    props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, classOf[StringDeserializer].getName)
    props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, classOf[ByteArrayDeserializer].getName)
    props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false")
    val consumer = new KafkaConsumer[String, Array[Byte]](props)
    try
      val name       = prefix + topic
      val partitions = consumer.partitionsFor(name, Duration.ofSeconds(10)).asScala.map(p => new TopicPartition(name, p.partition()))
      consumer.assign(partitions.asJava)
      val offsets = consumer.offsetsForTimes(partitions.map(_ -> java.lang.Long.valueOf(since)).toMap.asJava)
      partitions.foreach { tp =>
        Option(offsets.get(tp)) match
          case Some(o) => consumer.seek(tp, o.offset())
          case None    => consumer.seekToEnd(Seq(tp).asJava)
      }
      val deadline = System.currentTimeMillis() + within.toMillis
      var found: Option[Json] = None
      while found.isEmpty && System.currentTimeMillis() < deadline do
        consumer.poll(Duration.ofMillis(500)).asScala.foreach { r =>
          if found.isEmpty then
            Json.parse(String(r.value(), UTF_8)).toOption.filter(Expectations.includes(_, includes)).foreach(j => found = Some(j))
        }
      found.toRight(s"no message on $name including ${includes.render} within ${within.toSeconds}s")
    catch case e: Exception => Left(s"could not read ${prefix + topic}: ${e.getMessage}")
    finally consumer.close()
