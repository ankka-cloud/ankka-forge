package forge.fakes

import java.time.{Clock, Duration, Instant, ZoneId, ZoneOffset}

/** The time, which a test can move forward. */
final class Moving extends Clock:
  @volatile private var ahead: Duration = Duration.ZERO
  def pass(seconds: Long): Unit                  = ahead = ahead.plusSeconds(seconds)
  override def instant(): Instant                = Instant.now().plus(ahead)
  override def getZone: ZoneId                   = ZoneOffset.UTC
  override def withZone(zone: ZoneId): Clock     = this
