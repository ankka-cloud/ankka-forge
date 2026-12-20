package forge.domain

/**
 * The rules a purpose must meet before a proposal is stored (contracts/purpose-and-checks.md). Each
 * broken rule is reported in words a model can act on, so a proposal a builder sees is always
 * runnable: the Conversation agent is told which rule it broke and tries again.
 */
object ProposalRules:

  /** The most a check may wait for a listing to catch up (FR-032). */
  val MaxEventually = 20

  def problems(purpose: Purpose, brokerConfigured: Boolean): Vector[String] =
    purposeProblems(purpose, brokerConfigured) ++ purpose.checks.flatMap(checkProblems(purpose, _))

  def purposeProblems(purpose: Purpose, brokerConfigured: Boolean): Vector[String] =
    val p = Vector.newBuilder[String]
    if purpose.summary.trim.isEmpty then p += "the purpose needs a summary of what the application does"
    if purpose.operations.isEmpty then
      p += "the purpose offers no operations; a request with nothing in scope is declined, not proposed"
    duplicates(purpose.operations.map(_.id)).foreach(id => p += s"operation id '$id' is used twice")
    duplicates(purpose.operations.map(o => s"${o.method} ${o.path}"))
      .foreach(r => p += s"two operations share the route $r")
    purpose.operations.foreach { o =>
      if !o.id.matches("[a-z][a-z0-9-]*") then
        p += s"operation id '${o.id}' must be lowercase letters, digits and hyphens"
      if !Operation.Methods.contains(o.method) then
        p += s"operation '${o.id}' has method '${o.method}'; use one of ${Operation.Methods.toSeq.sorted.mkString(", ")}"
      if !o.path.startsWith("/") then p += s"operation '${o.id}' has a path that does not start with '/'"
      if o.path.startsWith("/_forge") then p += s"operation '${o.id}' uses /_forge, which is reserved"
      if o.effect != Operation.Reads && o.effect != Operation.Changes then
        p += s"operation '${o.id}' has effect '${o.effect}'; it must be 'reads' or 'changes'"
      if o.answeredBy != Operation.Code && o.answeredBy != Operation.Agent then
        p += s"operation '${o.id}' is answered by '${o.answeredBy}'; it must be 'code' or 'agent'"
      if o.method != "GET" && o.reads then
        p += s"operation '${o.id}' is a ${o.method} marked 'reads'; only a GET may read"
    }
    val ops = purpose.operations.map(o => o.id -> o).toMap
    duplicates(purpose.records.map(_.kind)).foreach(k => p += s"record kind '$k' is listed twice")
    purpose.records.foreach { r =>
      def reading(role: String, id: String): Option[Operation] =
        ops.get(id) match
          case None =>
            p += s"record kind '${r.kind}' names '$id' as its $role operation, and there is no such operation"
            None
          case Some(o) if !o.reads =>
            p += s"record kind '${r.kind}' names '$id' as its $role operation, which changes something; it must only read"
            None
          case found => found
      reading("read", r.read).foreach { o =>
        if !o.pathParameters.contains(r.id) then
          p += s"record kind '${r.kind}' is read by '${o.id}', whose path has no {${r.id}}"
      }
      reading("find", r.find).foreach { o =>
        if o.pathParameters.nonEmpty then
          p += s"record kind '${r.kind}' is found by '${o.id}', which must take no path parameter"
      }
    }
    if purpose.topics.nonEmpty && !brokerConfigured then
      p += "the purpose uses topics, and no broker is configured; leave out what needs topics and say why"
    duplicates(purpose.topics.map(_.name)).foreach(t => p += s"topic '$t' is listed twice")
    purpose.topics.foreach { t =>
      if t.direction != Topic.Produces && t.direction != Topic.Consumes then
        p += s"topic '${t.name}' has direction '${t.direction}'; it must be 'produces' or 'consumes'"
    }
    if purpose.checks.isEmpty then p += "the purpose has no acceptance checks; it needs at least one"
    duplicates(purpose.checks.map(_.id)).foreach(id => p += s"check id '$id' is used twice")
    p.result()

  def checkProblems(purpose: Purpose, check: Check): Vector[String] =
    val p    = Vector.newBuilder[String]
    val name = s"check '${check.id}'"
    val ops  = purpose.operations.map(o => o.id -> o).toMap
    if check.steps.isEmpty then p += s"$name has no steps"
    check.steps.zipWithIndex.foreach { (step, i) =>
      val at = s"$name, step ${i + 1}"
      step.kind match
        case CheckStep.Kind.Invalid =>
          p += s"$at must set exactly one of 'call', 'publish' and 'expectMessage'"
        case CheckStep.Kind.Call =>
          val opId = step.call.get
          ops.get(opId) match
            case None => p += s"$at calls '$opId', which is not an operation of the purpose"
            case Some(op) =>
              val supplied = step.params.getOrElse(Map.empty).keySet
              op.pathParameters.filterNot(supplied).foreach(x => p += s"$at calls '$opId' without its path parameter '$x'")
              if step.as.forall(_.trim.isEmpty) then p += s"$at must name the stand-in user it is made as, in 'as'"
              step.expect match
                case None => p += s"$at has no 'expect'"
                case Some(e) =>
                  if e.status < 100 || e.status > 599 then p += s"$at expects status ${e.status}, which is not an HTTP status"
                  e.body.foreach { b =>
                    if b.setCount != 1 then
                      p += s"$at must expect the body in exactly one way: equals, includes, text or conveys"
                    if b.conveys.isDefined && !op.answeredByAgent then
                      p += s"$at uses 'conveys' on '$opId', which is answered by code; expect the exact answer"
                  }
                  e.eventually.foreach { secs =>
                    if !op.reads then p += s"$at uses 'eventually' on '$opId', which changes something; only a reading step may wait"
                    if secs < 1 || secs > MaxEventually then p += s"$at waits ${secs}s; 'eventually' must be 1 to $MaxEventually"
                  }
              if op.changes && !mentionsRun(step) then
                p += s"$at changes something without ${Purpose.RunToken} in its parameters or body; every id a check creates must contain ${Purpose.RunToken}"
        case CheckStep.Kind.Publish =>
          val t = step.publish.get
          if !purpose.topics.exists(x => x.name == t && x.direction == Topic.Consumes) then
            p += s"$at publishes to '$t', which is not a topic the application consumes"
          if step.message.isEmpty then p += s"$at publishes no message"
        case CheckStep.Kind.ExpectMessage =>
          val t = step.expectMessage.get
          if !purpose.topics.exists(x => x.name == t && x.direction == Topic.Produces) then
            p += s"$at expects a message on '$t', which is not a topic the application produces"
          if step.within.forall(w => w < 1 || w > 60) then p += s"$at must wait 1 to 60 seconds, in 'within'"
    }
    // A judged answer is never the only evidence when an exact one exists (FR-012a).
    check.steps.zipWithIndex.foreach { (step, i) =>
      if step.expect.flatMap(_.body).exists(_.conveys.isDefined) then
        val later = check.steps.drop(i + 1)
        val exactRead = later.exists { s =>
          s.call.flatMap(ops.get).exists(_.reads) &&
          s.expect.flatMap(_.body).exists(b => b.equals.isDefined || b.includes.isDefined)
        }
        if !exactRead then
          p += s"$name, step ${i + 1} is judged; follow it with a reading step that checks what the agent's work stored with 'equals' or 'includes'"
    }
    val decisive = check.steps.exists { s =>
      s.kind == CheckStep.Kind.Call && s.expect.exists { e =>
        (e.status >= 200 && e.status < 300 && e.body.isDefined) || e.status >= 400
      }
    } || check.steps.exists(_.kind == CheckStep.Kind.ExpectMessage)
    if !decisive then
      p += s"$name never checks an answer: at least one step must expect a 2xx with a body, or a refusal by its status"
    p.result()

  private def mentionsRun(step: CheckStep): Boolean =
    step.params.exists(_.values.exists(_.contains(Purpose.RunToken))) ||
      step.query.exists(_.values.exists(_.contains(Purpose.RunToken))) ||
      step.body.exists(_.render.contains(Purpose.RunToken))

  private def duplicates(values: Vector[String]): Vector[String] =
    values.groupBy(identity).collect { case (v, vs) if vs.size > 1 => v }.toVector.sorted
