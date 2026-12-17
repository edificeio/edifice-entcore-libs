# Broker module

## Presentation

This module is a multimodule project that provides a broker client for the ENT outside of Vert.x's event bus.

## Modules

### broker-api

This module contains :
- the DTOs used by the broker's listeners
- the annotations used to mark the listeners `@BrokerListener`

Every object that is handled by one of the listeners must be typed and this type should be in this module.

This module should be added as dependency in the other modules that need to communicate with the broker.

### broker-proxy

This module contains only interfaces that describe the events that should go directly from the broker to the event bus.

Example :

```java
public interface DirectoryBrokerListener {

  @BrokerListener(subject = "directory.group.manual.create", proxy = true)
  Future<CreateGroupResponseDTO> createManualGroup(CreateGroupRequestDTO request);

  @BrokerListener(subject = "directory.group.manual.update", proxy = true)
  Future<UpdateGroupResponseDTO> updateManualGroup(UpdateGroupRequestDTO request);

  // ...
}
```

This will automatically generate the code that will :
1. listen to the events `directory.group.manual.create` and `directory.group.manual.update` on the broker
2. forward all events to the event bus with the same subject
3. forward the response to the broker

Typically, an ENT module that want to implement such a listener will do the following :

```java

import io.vertx.core.Vertx;

public final class DirectoryBrokerListenerImpl implements DirectoryBrokerListener {
  private final Vertx vertx;
  public DirectoryBrokerListenerImpl(final Vertx vertx){
    this.vertx = vertx;
  }

  @Override
  public Future<CreateGroupResponseDTO> createManualGroup(CreateGroupRequestDTO request) {
    // Do stuff here
  }

  @Override
  public Future<UpdateGroupResponseDTO> updateManualGroup(UpdateGroupRequestDTO request) {
    // Do stuff here
  }
}

// In the main verticle
@Override
public void start(final Promise<Void> startPromise) throws Exception {
  super.start(startPromise);
  BrokerProxyUtils.addBrokerProxy(new DirectoryBrokerListenerImpl(vertx), vertx);
}
```

The real implementation is `entcore/directory/src/main/java/org/entcore/directory/listeners/DirectoryBrokerListenerImpl.java`.

When a subject contains placeholders (e.g. `share.group.upsert.{application}` in `ShareBrokerListener`), pass their values as `AddressParameter`s (as in `edifice_mods/blog`, `Blog.java`):

```java
BrokerProxyUtils.addBrokerProxy(new ShareBrokerListenerImpl(securedActions, shareService), vertx, new AddressParameter("application", "blog"));
```

### broker-nats

This module contains the necessary code to interact with NATS.

It provides the annotation processor `BrokerListenerProcessor`.
It should be added like that to the `pom.xml` of modules that contains @BrokerListener annotated methods :

```xml

<dependencies>
    ...
    <!-- To get the annotation -->
    <dependency>
        <groupId>org.entcore</groupId>
        <artifactId>broker-api</artifactId>
        <version>${project.version}</version>
    </dependency>
</dependencies>
...
<build>
    <plugins>
        <!-- To process the annotation -->
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <executions>
                <execution>
                    <id>default-compile</id>
                    <configuration>
                        <annotationProcessors>
                            <annotationProcessor>org.entcore.broker.nats.BrokerListenerProcessor</annotationProcessor>
                            <annotationProcessor>fr.wseduc.processor.ControllerAnnotationProcessor</annotationProcessor>
                        </annotationProcessors>
                    </configuration>
                </execution>
            </executions>
        </plugin>
    </plugins>
</build>
```
### broker

This module actually starts the broker (in the case of NATS it will connect to the cluster) and registers the listeners.

To add a listener :
1. Add it to the package `org.entcore.broker.listener` (or in a subpackage)
2. Add the `@BrokerListener` annotation to the methods that should handle NATS events
3. Add the request type and response POJO to the `broker-api` module

#### Installation

From the root of the `edifice-entcore-libs` repository (there is no `build.sh` in `broker-parent`):

```shell
./build.sh init
```



