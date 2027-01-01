# Common Client

[CompletableFuture]: https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CompletableFuture.html

[Jackson]: https://github.com/FasterXML/jackson

[JavaHttp]: https://openjdk.org/groups/net/httpclient/intro.html

[ApacheHttp]: https://hc.apache.org/httpcomponents-client-5.7.x/

[OkHttp]: https://lysine.dev/okhttp/

[Vertx]: https://vertx.io/docs/vertx-web-client/java/

![Quality Gate](https://github.com/chavaillaz/common-client/actions/workflows/code-quality.yml/badge.svg)
![Dependency Check](https://github.com/chavaillaz/common-client/actions/workflows/dependency-check.yml/badge.svg)
[![Maven Central](https://maven-badges.sml.io/sonatype-central/com.chavaillaz/common-client/badge.svg?subject=Maven%20Central&color=blue)](https://maven-badges.sml.io/sonatype-central/com.chavaillaz/common-client)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)

This library helps you to easily create other libraries interacting with services using asynchronous requests and
returning [CompletableFuture][CompletableFuture]. The serialization and deserialization of domain objects are performed
using [Jackson 3][Jackson].

Presently, it supports the following HTTP clients:

- [Java HTTP client][JavaHttp] (included since Java 11)
- [Apache HTTP client][ApacheHttp] 5.7
- [OkHttp client][OkHttp] 5.5
- [Vert.x client][Vertx] 5.2

## Requirements

- **Java 17** or later
- **One of the HTTP clients** above, which a library built on this one declares as a dependency of its own, all of
  them being optional dependencies of this library, but for the one of the JDK
    - With Maven, OkHttp is the `com.squareup.okhttp3:okhttp-jvm` artifact, its `okhttp` one holding no class

The library is a named module, `com.chavaillaz.client.common`, exporting all its packages. It requires the modules of
Apache HttpClient, OkHttp and Vert.x statically, so that a module built on it requires the one it calls through, and
needs no other to compile. With Apache HttpClient, it requires `jdk.net` as well, which the jars of that one use without
declaring it.

## Installation

The dependency is available in maven central (see badge for version):

```xml
<dependency>
    <groupId>com.chavaillaz</groupId>
    <artifactId>common-client</artifactId>
</dependency>
```

The library is annotated with [JSpecify](https://jspecify.dev): every package is `@NullMarked`, meaning every
parameter, return type and field is non-null unless marked `@Nullable`, such as the content a client deserializes
from a response without body, so that static analysis tools (IDE inspections, NullAway, the Checker Framework, ...)
can catch null-safety issues in the code built on it.

### Snapshots

Every push to `master` passing the code quality checks publishes its snapshot, under the version of its POM, to
[GitHub Packages](https://github.com/chavaillaz/common-client/packages), for an application to try a change
before its release. Maven downloads the latest build of that version once it looks for a newer one: once a day,
or at every build run with `-U`. GitHub asks for a token to download from it, even for a public package: a
personal access token (classic) with the `read:packages` scope, which goes in the settings of Maven
(`~/.m2/settings.xml`) under the identifier of the repository the application declares:

```xml
<repository>
    <id>github-common-client</id>
    <url>https://maven.pkg.github.com/chavaillaz/common-client</url>
    <releases>
        <enabled>false</enabled>
    </releases>
</repository>
```

```xml
<server>
    <id>github-common-client</id>
    <username>YOUR_GITHUB_USERNAME</username>
    <password>YOUR_TOKEN</password>
</server>
```

## Usage

- Create the interfaces corresponding to every API you want to interact with, such as
  [UserApi](src/test/java/com/chavaillaz/client/common/model/UserApi.java) in the tests of this library
    - Make them extend `AutoCloseable`, as closing one closes the HTTP client behind it
    - Always return completable futures, either `CompletableFuture<YourDomainType>` or `CompletableFuture<Void>`
    - They fail with a [ClientException](src/main/java/com/chavaillaz/client/common/exception/ClientException.java):
      `ResponseException` when the service answers with an error, `RequestException` when it does not answer. A message
      shows 1,000 characters at most of what the service answered: the `getBody` method of a `ResponseException` and the
      `getContent` method of a `DeserializationException` give the whole of it
    - Their continuations run on the default executor of `CompletableFuture`, in general the common pool, unless the
      implementations of the API override the `executor` method to give another one
    - Giving one up, by cancelling it or limiting its time with `orTimeout`, aborts its request, except with Vert.x,
      which cannot abort one. Giving up a future derived from it, such as the one of `thenApply`, is not enough
- Create the authentication method for your service (in case it does not already exist) by extending
  [Authentication](src/main/java/com/chavaillaz/client/common/security/Authentication.java)
    - Presently, there are token and password authentications available
    - No message and no log of the library shows what it fills. At `TRACE` level, the log has the whole JSON sent and
      received, whatever it holds
- Create an implementation of your interfaces by extending the available abstract classes for each HTTP client, such as
  [JavaHttpUserApi](src/test/java/com/chavaillaz/client/common/java/JavaHttpUserApi.java)
    - For Apache HTTP:
      [AbstractApacheHttpClient](src/main/java/com/chavaillaz/client/common/apache/AbstractApacheHttpClient.java)
    - For Java HTTP:
      [AbstractJavaHttpClient](src/main/java/com/chavaillaz/client/common/java/AbstractJavaHttpClient.java)
    - For OkHttp:
      [AbstractOkHttpClient](src/main/java/com/chavaillaz/client/common/okhttp/AbstractOkHttpClient.java)
    - For Vert.x:
      [AbstractVertxHttpClient](src/main/java/com/chavaillaz/client/common/vertx/AbstractVertxHttpClient.java)
    - Write the URL of a request with its parameters in braces, such as `/users/{0}`: each value is percent-encoded,
      whatever it holds, unless `{+0}` asks for it as it is, to give several segments of the path or a value already
      encoded. One slash joins it to the base URL, whether one of them has it, both or none, and what either has
      outside ASCII is encoded in UTF-8
    - A request is declared as JSON. One sending something else has to replace its `Content-Type`, as the
      implementations in the tests do: for a form with every client but OkHttp, for a multipart body with Java HTTP and
      Vert.x
    - Ask for a list, or for any other generic type, with `new TypeReference<>() {}` in place of its class: the compiler
      completes it with the type of the future returned
    - A request to a whole URL, such as one the service gave, only has the headers and the cookies of the authentication
      if it goes to the service: the scheme, the host and the port of the base URL, or its host over HTTPS where the
      base URL has HTTP. Override the `isTrusted` method for a service having another address as well
    - Every client follows redirects: up to 5 in a row with Java HTTP, never from HTTPS to HTTP, 50 with Apache HTTP, 20
      with OkHttp and 16 with Vert.x, which only follows the ones of a `GET` or a `HEAD`, and a 303. To follow none,
      build the HTTP client so, or override the `followsRedirects` method with Java HTTP. A redirect nobody followed
      fails with a `ResponseException`, except a 302 or a 303 for a `Void`: many services answer so once they are done
    - A redirect within the service keeps the credentials, and one to any other service goes on without them, up to its
      end. Those are `Authorization`, `Cookie` and the headers the authentication fills: add to `getCredentialHeaders()`
      the name of any other one a request has. A Java HTTP client built to follow redirects itself keeps most of them
    - Read a response, when `sendAsync` does not do it for you, with the `read` method rather than `thenApply`: giving up
      the future of the latter would not abort the request
    - Every client reads the files of `multipartWithFiles` while it sends them, rather than holding them in memory. The
      `InputStream` of a response is read as it comes with Java HTTP and OkHttp, but holds the whole body in memory with
      Apache HTTP and Vert.x
    - Closing one closes the HTTP client it was given, which then works for no other one either, except with Java HTTP,
      whose client needs no closing
- Create the interface of a central client to manage and get the APIs, such as
  [UserClient](src/test/java/com/chavaillaz/client/common/model/UserClient.java)
    - Make it extend [Client](src/main/java/com/chavaillaz/client/common/Client.java) to have methods to set
      proxy and authentication information
- Create an implementation of it for each HTTP client by extending
  [AbstractClient](src/main/java/com/chavaillaz/client/common/AbstractClient.java), such as
  [JavaHttpUserClient](src/test/java/com/chavaillaz/client/common/java/JavaHttpUserClient.java)
    - Build the HTTP client with the `defaultHttpClientBuilder` of `JavaHttpUtils`, `ApacheHttpUtils` or `OkHttpUtils`,
      or the `defaultWebClientOptions` of `VertxUtils`, which take the proxy. The `Vertx` instance a web client is
      created with is for the application to close
    - Use [LazyCachedObject](src/main/java/com/chavaillaz/client/common/utility/LazyCachedObject.java) to simplify
      the cache management of your APIs. It gives the same API each time, also once that one is closed: close an API
      when the application is done with the service, not after each use
    - Set the proxy and the authentication before getting an API: one already obtained keeps those it was created with.
      For a token that expires, have the client set its `authentication` to a `TokenAuthentication` overriding
      `getToken`, which each request asks for the current one
    - An application gives it the URL of its proxy, if any, such as `http://proxy.mycompany.com:3128`. A user name in it
      is not supported, and only Apache HTTP encrypts the connection to a proxy whose URL starts with `https://`.
      Without one, a request goes through the proxy of the JVM, if any (`https.proxyHost` and the like), except with
      Vert.x, which only uses the one it is given

### Coming from version 2

Version 3 moves to Jackson 3, OkHttp 5 and Vert.x 5, with the changes they bring. The library itself changes what
follows, which no compiler tells:

- **The JSON mapper takes the defaults of Jackson 3.** Among others, a `null` for a primitive fails the call instead of
  giving 0 or `false`, as does text after the JSON. An enum is read and written through its `toString`, and a duration
  is written as text. The properties are written in alphabetical order, after the ones of the constructor or the record.
  The ones a class does not have are ignored, where they failed the call, and a collection with a getter but no setter
  stays empty. An implementation wanting another behaviour sets its own `objectMapper`.
- **The values of a URL are percent-encoded.** A template giving several segments of the path in one value, or a value
  the application encodes itself, has to ask for it as it is, with `{+0}` instead of `{0}`. An apostrophe is written
  once, no longer doubled.
- **One slash joins the base URL and a path**, even when both have it, or none. A path which completed the last segment
  of the base URL, such as `2/users` after `https://host/api/v`, has to give the whole segment.
- **The credentials only go to the service**, no longer to whatever host a whole URL names, or a redirect. A service
  writing its URLs with another address than the base URL needs an override of `isTrusted`. With Vert.x, the limit and
  the handler an application gives its client for redirects do not count.
- **Java HTTP forgets the cookies a service sets**: neither its next requests nor the one a redirect leads to have
  them. The three others never kept them from one request to the next. An application that needs a session asks its
  client for it, as the documentation of each `defaultHttpClientBuilder`, and of `defaultWebClientOptions` for Vert.x,
  tells.
- **Java HTTP follows redirects**, as the three others already did. An implementation wanting none has to override
  `followsRedirects`.
- **A redirect nobody followed is a failure**, except a 302 or a 303 for a `Void`. The result was `null`, or the page of
  the redirect.
- **The URL of a proxy is refused if it is not understood**, or has a user name, with an `IllegalArgumentException`. It
  meant no proxy at all, even for `proxy.mycompany.com:3128` or `http://proxy.mycompany.com`, which work now.
- **A request fails once the service is silent for 30 seconds**, as it already did with OkHttp. A slower service needs a
  longer limit:
    - With Java HTTP, the `timeout` of a request, or of all of them in an override of `requestBuilder`; the JDK also
      applies it to the whole upload and, from Java 26 on, to the whole download
    - With Apache HTTP, the `setSoTimeout` of an `IOReactorConfig` given to the builder of the client, the response
      timeout of a request only replacing it over HTTP/1.1
    - With Vert.x, the `setIdleTimeout` of the options, as does a body given in one buffer which takes longer to send
- **Java HTTP sends a request without TLS over HTTP/1.1**, whatever the version of the client, as some services ignore
  the body of a request offering HTTP/2 there. The same goes for a body beyond 65,535 bytes, or of unknown length, over
  TLS as well: the client does not tell when it is sent over HTTP/2. An application wanting HTTP/2 all the same has to
  ask for that `version` in an override of `requestBuilder`, and the limit then includes the whole upload.
- **A request without response fails with a `RequestException`**, whose cause is the exception of the HTTP client. Java
  HTTP and Vert.x gave that one itself.
- **A message no longer has the whole answer of the service**, but 1,000 characters of it at most, nor the text of an
  object that could not be serialized, but its class. The `getBody` method of a `ResponseException` and the new
  `getContent` method of a `DeserializationException` give the whole answer.
- **The continuations of a future run on the common pool**, as they already did with Java HTTP. The three others ran
  them on the thread receiving the answers of the service, which received no other one meanwhile. A continuation that
  takes long, such as one reading a stream, needs an executor of its own.
- **Giving up a future aborts its request**, whether by cancelling it or limiting its time with `orTimeout`. Only
  cancelling the one of Java HTTP did. A request to be kept going needs the limit on a copy of its future (`copy()`).
- **Apache HTTP no longer repeats a request answered with 429 or 503**, after a second or as long as the service asked
  for. An application relying on it has to repeat the request itself.
- **Java HTTP and Apache HTTP read the files of an upload while it is sent**, as OkHttp and Vert.x already did. They
  have to stay until its future ends.
- **Closing an implementation closes its OkHttp client**, as it already did with Apache HTTP and Vert.x. One shared by
  several implementations, or with the rest of the application, stops working for all of them.
- **Every client sends a form URL-encoded in UTF-8.** Apache HTTP encoded it in ISO-8859-1, as it did with the names
  of files, and OkHttp sent it as `multipart/form-data`: a service reading only that one needs a `MultipartBody`
  instead of `OkHttpUtils.formData`.
- **Vert.x reads an answer in the charset it declares**, as the three others already did, rather than always in UTF-8.
- **A user name and a password are encoded in UTF-8**, where Java 17 took the charset of the machine.
- **A token or password authentication is no longer an `AnonymousAuthentication`**: an `instanceof` tells them apart.
- **A token with a line break is refused** with an `IllegalArgumentException`, even if the break is only the one ending
  the file it was read from. Apache HTTP sent the token without it.
- **Every client sends the name of a file alike.** A quote, a backslash or a control character in it is
  percent-encoded, `%22` for a quote, where each client had its own way.

## Contributing

A feature request or a bug report is welcome as an issue, and a change as a pull request from a fork.

The build needs **JDK 17 or later** and Maven 3.9 or later, and says so on an older one. Everything it checks runs
with:

```shell
mvn verify
```

A change is ready once that passes, which takes:

- **Tests covering it.** They assert with [AssertJ](https://assertj.github.io/doc/), and each is named by a
  sentence saying what the library does (its `@DisplayName`). A test still running after a minute fails,
  rather than leaving the build hung on it. A scenario every HTTP client plays goes in `AbstractUserApiTest`, which
  the test of each client extends, against a service [WireMock](https://wiremock.org/docs/) stands for.
- **The code style of IntelliJ IDEA**, as it comes, but for the order of the imports below.
- **Imports in order**, which Checkstyle verifies (see [checkstyle.xml](checkstyle.xml)): the static ones,
  then those of `java`, `javax` and `jakarta`, then those of third parties, then those of `com.chavaillaz`,
  each group sorted alphabetically and separated from the next by a blank line, with no star import and none
  left unused.
- **No compiler warning.** Every check of the compiler is on (`-Xlint:all`), and a warning fails the build,
  on JDK 17 as on any later one, whose compiler adds checks of its own.

Every pull request, and every push to `master`, is built that way on Java 17 and on every later long-term
support version, with the coverage of the tests measured, and failing once they cover less than 80% of the lines
or of the branches of the library: `mvn clean -Pcoverage verify` writes the same report to `target/site/jacoco`,
the `clean` keeping the data of an earlier build out of it.

### Releasing

A release is made by the maintainer, from a clean working tree of `master` as it is on GitHub, or of the branch
of an earlier version (such as `2.2.x`): `sh release.sh` asks for the version, offering the one the POM builds
and asking twice for any other, sets it in the POM, and pushes that commit as a tag of the same name. If
anything stops it before that push, the branch and the tags stay as they were. `master` moves to the next minor
version, such as `2.2.0-SNAPSHOT` after `2.1.0`, and the branch of an earlier version to the next patch, such as
`2.2.2-SNAPSHOT` after `2.2.1`, unless it builds a later one already, in a commit of its own to push before the
next release: Maven sorts the snapshot of a version before its release.
Publishing a GitHub release for that tag then starts the [workflow](.github/workflows/maven-publish.yml)
building, signing and publishing the artifacts to Maven Central, and publishing the JAR to GitHub Packages. The
same workflow publishes the snapshot of `master` to GitHub Packages once the code quality checks pass on a push,
and can be run by hand on a branch to publish the snapshot of that branch.

## License

This project is under Apache 2.0 License.