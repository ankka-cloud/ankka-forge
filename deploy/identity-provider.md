# Setting up the identity provider for a forge instance

Done once, by someone who can administer the installation's Keycloak, at
`https://auth.<base domain>/admin/`, in the realm `ankka`. The forge needs two roles, a client
scope that puts the subject, the roles and the forge's audience in a token, and a client for the
forge's page. The realm has none of Keycloak's usual built-in scopes, which is why the scope is
made by hand: a client without it gets tokens with no subject and no roles.

## 1. The roles

Realm roles, under **Realm roles → Create role**:

- `forge-builder`: may talk to the instance, ask it questions, and confirm and cancel changes.
- `forge-application-user`: may call the application the instance has built.

(Other names work; set `FORGE_BUILDER_ROLE` and `FORGE_APPLICATION_ROLE` to match.)

## 2. The client scope

**Client scopes → Create client scope**: name `ankka-forge`, type *Default*, protocol OpenID
Connect, *Include in token scope* on. Then, under its **Mappers → Add mapper → By configuration**:

| Mapper type | Name | Settings |
|---|---|---|
| User Property | `sub` | Property `id`, token claim name `sub`, add to access token and ID token |
| User Realm Role | `realm roles` | Token claim name `realm_access.roles`, multivalued, add to access token |
| Audience | `forge audience` | Included client audience `ankka-forge`, add to access token and ID token |
| User Property | `name` | Property `username`, token claim name `preferred_username`, add to access and ID token |

## 3. The client

**Clients → Create client**:

- Client ID `ankka-forge` (or set `FORGE_OIDC_CLIENT`).
- Client authentication **on** (confidential); standard flow **on**; everything else off.
- Valid redirect URI `<FORGE_PUBLIC_URL>/auth/callback`; valid post-logout redirect URI
  `<FORGE_PUBLIC_URL>/`; web origin `<FORGE_PUBLIC_URL>`.
- Under **Advanced → Proof Key for Code Exchange Code Challenge Method**: `S256`.
- Under **Client scopes**: add `ankka-forge` as a *Default* scope.
- Under **Credentials**: copy the client secret into the Secret `forge-secrets` as
  `oidc-client-secret`.

## 4. People

For each person, under **Users → (the user) → Role mapping → Assign role**, assign
`forge-builder`, `forge-application-user`, both, or neither. A user needs a verified email, a first
name and a last name to sign in to this realm.

A role withdrawn here stops being honoured within five minutes: the life of one access token.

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
