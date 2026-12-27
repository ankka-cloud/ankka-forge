package forge.fakes

import ch.qos.logback.classic.{Logger, LoggerContext}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import org.slf4j.LoggerFactory

import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters.*

/** Every line logged from when it is made until `stop`. */
final class Logged:
  private val said = ConcurrentLinkedQueue[String]()
  private val root = LoggerFactory.getILoggerFactory.asInstanceOf[LoggerContext].getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME): Logger
  private val keep = new AppenderBase[ILoggingEvent]:
    override def append(e: ILoggingEvent): Unit =
      said.add(e.getFormattedMessage + Option(e.getThrowableProxy).fold("")(t => s" ${t.getMessage}")): Unit
  keep.setContext(root.getLoggerContext)
  keep.start()
  root.addAppender(keep)

  def lines: Vector[String] = said.asScala.toVector
  def stop(): Unit          = root.detachAppender(keep): Unit
