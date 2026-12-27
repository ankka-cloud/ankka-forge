---
title: Set up the identity provider
description: Create the two roles, the client scope and the confidential client a forge instance needs in the installation's Keycloak realm, and give people their roles.
kind: guide
related: [concepts/roles-and-access.md, reference/configuration.md, get-started/install.md]
---

# Set up the identity provider

A forge instance needs, in the installation's Keycloak realm `ankka`: two realm roles, a client scope
that puts the subject, the roles and the forge's audience into tokens, and a confidential client for
the core's page. It is done once, by someone who can administer the realm, at
`https://auth.<base domain>/admin/`.

The realm has none of Keycloak's usual built-in client scopes, which is why the scope is made by hand:
a client without it gets tokens with no subject and no roles, and every sign-in fails.

## 1. The roles

Under **Realm roles → Create role**, create:

- `forge-builder`: may talk to the instance, ask it questions, and confirm and cancel changes.
- `forge-application-user`: may call the application the instance has built.

Other names work; set `FORGE_BUILDER_ROLE` and `FORGE_APPLICATION_ROLE` to match.

## 2. The client scope

Under **Client scopes → Create client scope**: name `ankka-forge`, type *Default*, protocol OpenID
Connect, *Include in token scope* on. Then under its **Mappers → Add mapper → By configuration**:

| Mapper type | Name | Settings |
|---|---|---|
| User Property | `sub` | Property `id`, token claim name `sub`, add to access token and ID token |
| User Realm Role | `realm roles` | Token claim name `realm_access.roles`, multivalued, add to access token |
| Audience | `forge audience` | Included client audience `ankka-forge`, add to access token and ID token |
| User Property | `name` | Property `username`, token claim name `preferred_username`, add to access token and ID token |

The audience is what the application's access check requires of a token, so a token issued to another
client of the realm is refused by the application.

## 3. The client

Under **Clients → Create client**:

- Client ID `ankka-forge`, or another name with `FORGE_OIDC_CLIENT` set to match.
- Client authentication **on** (confidential); standard flow **on**; everything else off, unless step 6
  applies.
- Valid redirect URI `<FORGE_PUBLIC_URL>/auth/callback`; valid post-logout redirect URI
  `<FORGE_PUBLIC_URL>/`; web origin `<FORGE_PUBLIC_URL>`.
- Under **Advanced → Proof Key for Code Exchange Code Challenge Method**: `S256`.
- Under **Client scopes**: add `ankka-forge` as a *Default* scope.
- Under **Credentials**: copy the client secret. It goes into the Secret `forge-secrets` as
  `oidc-client-secret`.

## 4. People

For each person, under **Users → (the user) → Role mapping → Assign role**, assign `forge-builder`,
`forge-application-user`, both, or neither. A user needs a verified email, a first name and a last name
to sign in to this realm.

A role withdrawn here stops being honoured within five minutes, the life of one access token. The forge
has no screen for managing people: who exists and which roles they hold is decided here.

## 5. An actor, if there is one

A program that acts for a builder, such as an assistant in a meeting, needs a client of its own, made as
that program's documentation says. For the core to admit it:

- Under the client's **Client scopes**, add `ankka-forge` as a *Default* scope. Its tokens then carry the
  person, their roles and the forge's audience, and Keycloak puts the client's ID in `azp` by itself.
- Set `FORGE_ACTORS` on the core to that client ID; separate several with commas.
- Leave **Service accounts roles** off for the client, and never give a service account `forge-builder`:
  its tokens name the client too, and the program would be a builder with no person present.

The person must hold `forge-builder`. The program's tokens are also good for calling the application when
the person holds `forge-application-user`. To shut an actor out, take it off the list and apply the core's
descriptor again.

## 6. An acting service, if there is one

A service of the same ankka installation can read the core for a builder who gave it a leave. A leave
token carries no roles, so the core must be able to ask this realm whether the person is a builder:

- On the client `ankka-forge`, under **Settings → Capability config**, turn **Service accounts roles** on.
- Under its **Service accounts roles → Assign role**, assign `view-users` of the client
  `realm-management`.
- Set `FORGE_ACTING_SERVICES` on the core to `<project>/<service>`, as the platform names the service;
  separate several with commas.

`view-users` is the narrowest role Keycloak has for this, and it lets the core's client read every person
in the realm. The core asks two things, about the person who gave the leave and no one else: whether they
may sign in, and which realm roles they hold, those held through a group included. The answer is kept in
memory for a minute. Leave this step out when `FORGE_ACTING_SERVICES` is unset.

Without it the core starts, says in its log and on its page that it could not ask about roles, and refuses
every leave; the page and actors work as before. The service needs nothing in this realm: whether it may
act for people is set at the platform. To shut it out, take it off the list and apply the core's
descriptor again.

## How the core reaches it

People's browsers and tokens use the public issuer, `FORGE_ISSUER`
(`https://auth.<base domain>/realms/ankka`). The core itself reaches Keycloak inside the cluster, at
`FORGE_OIDC_BACKCHANNEL` (by default `https://ankka-keycloak-service.ankka-auth.svc:8443`), to exchange
codes, read the keys and, for a leave, ask about a person's roles. It names the same address in the descriptors it applies to the application, so
that the platform beside the application fetches the realm's public keys there too, trusting the
installation's service authority, and follows a change of keys by itself.
