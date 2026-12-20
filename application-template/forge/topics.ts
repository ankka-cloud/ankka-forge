// Topic names. PROTECTED: part of the forge's template; the agent cannot change it.
//
// The application is deployed twice from one image: as the running application and as the proving copy
// the forge checks every version on. A topic name written as a plain string would be the same topic on
// both, and the proving copy would read and publish the running application's messages. So every topic
// name comes from `topic(name)`, which prefixes it on the proving copy with FORGE_TOPIC_PREFIX.
//
//   static readonly topic = topic("deliveries")    // "deliveries" running, "proving.3.deliveries" proving

const made = new Set<string>()

export function topicPrefix(env: NodeJS.ProcessEnv = process.env): string {
  return env.FORGE_TOPIC_PREFIX ?? ""
}

/** The name of topic `name` for this deployment. */
export function topic(name: string): string {
  if (!/^[A-Za-z0-9._-]+$/.test(name)) throw new Error(`topic name '${name}' must be letters, digits, '.', '_' or '-'`)
  const full = topicPrefix() + name
  made.add(full)
  return full
}

/** Whether a name was made by `topic()`. Used by the guard; not by the agent. */
export function madeByTopic(name: string): boolean {
  return made.has(name)
}
