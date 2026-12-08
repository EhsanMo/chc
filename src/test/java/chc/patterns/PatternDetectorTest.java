package chc.patterns;

import static org.assertj.core.api.Assertions.assertThat;

import chc.structure.StructuralFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PatternDetectorTest {

  private final PatternDetector detector = new PatternDetector();

  @Test
  void flagsSingletonForPrivateConstructorWithStaticInstanceAccessor(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Config.java",
            """
            package pkg;
            public class Config {
              private static final Config INSTANCE = new Config();
              private Config() {}
              public static Config getInstance() { return INSTANCE; }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).type()).isEqualTo(PatternType.SINGLETON);
    assertThat(found.get(0).classesFor(PatternRole.INSTANCE_HOLDER)).containsExactly("pkg.Config");
  }

  @Test
  void doesNotFlagSingletonWhenConstructorIsPublic(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Plain.java",
            """
            package pkg;
            public class Plain {
              private static final Plain INSTANCE = new Plain();
              public Plain() {}
              public static Plain getInstance() { return INSTANCE; }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).isEmpty();
  }

  @Test
  void flagsSingletonWithRenamedClass(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/C1.java",
            """
            package pkg;
            public class C1 {
              private static final C1 INSTANCE = new C1();
              private C1() {}
              public static C1 getInstance() { return INSTANCE; }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).type()).isEqualTo(PatternType.SINGLETON);
    assertThat(found.get(0).classesFor(PatternRole.INSTANCE_HOLDER)).containsExactly("pkg.C1");
  }

  @Test
  void flagsFactoryMethodForPublicMethodReturningNewInstanceOfAbstractType(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/ShapeFactory.java",
            """
            package pkg;
            public class ShapeFactory {
              public Shape createShape(String kind) { return new Circle(kind); }
            }
            """)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {}
            """)
        .write(
            "pkg/Circle.java",
            """
            package pkg;
            public class Circle extends Shape { Circle(String kind) {} }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance fm = found.get(0);
    assertThat(fm.type()).isEqualTo(PatternType.FACTORY_METHOD);
    assertThat(fm.classesFor(PatternRole.CREATOR)).containsExactly("pkg.ShapeFactory");
    assertThat(fm.classesFor(PatternRole.PRODUCT)).containsExactly("pkg.Shape");
    assertThat(fm.classesFor(PatternRole.CONCRETE_PRODUCT)).containsExactly("pkg.Circle");
  }

  @Test
  void doesNotCrashOnVoidMethodWhoseNestedLambdaReturnsNewInstance(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Runner.java",
            """
            package pkg;
            import java.util.function.Supplier;
            public class Runner {
              public void run() {
                Supplier<Object> s = () -> { return new Object(); };
              }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).isEmpty();
  }

  @Test
  void flagsTemplateMethodWhenConcreteMethodCallsOwnAbstractHook(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Algorithm.java",
            """
            package pkg;
            public abstract class Algorithm {
              public final void run() { step(); }
              protected abstract void step();
            }
            """)
        .write(
            "pkg/QuickSort.java",
            """
            package pkg;
            public class QuickSort extends Algorithm {
              protected void step() { /* sort */ }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance tm = found.get(0);
    assertThat(tm.type()).isEqualTo(PatternType.TEMPLATE_METHOD);
    assertThat(tm.classesFor(PatternRole.ABSTRACT_TEMPLATE)).containsExactly("pkg.Algorithm");
    assertThat(tm.classesFor(PatternRole.CONCRETE_STEP)).containsExactly("pkg.QuickSort");
  }

  @Test
  void flagsObserverForListenerListWithRegisterAndNotifyMethods(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Subject.java",
            """
            package pkg;
            import java.util.List;
            import java.util.ArrayList;
            public class Subject {
              private List<ChangeListener> listeners = new ArrayList<>();
              public void addChangeListener(ChangeListener l) { listeners.add(l); }
              public void notifyListeners() { for (ChangeListener l : listeners) { l.changed(); } }
            }
            """)
        .write(
            "pkg/ChangeListener.java",
            """
            package pkg;
            public interface ChangeListener { void changed(); }
            """)
        .write(
            "pkg/KeyListener.java",
            """
            package pkg;
            public class KeyListener implements ChangeListener { public void changed() {} }
            """)
        .write(
            "pkg/MouseListener.java",
            """
            package pkg;
            public class MouseListener implements ChangeListener { public void changed() {} }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance obs = found.get(0);
    assertThat(obs.type()).isEqualTo(PatternType.OBSERVER);
    assertThat(obs.classesFor(PatternRole.SUBJECT)).containsExactly("pkg.Subject");
    assertThat(obs.classesFor(PatternRole.OBSERVER_IFACE)).containsExactly("pkg.ChangeListener");
    assertThat(obs.classesFor(PatternRole.CONCRETE_OBSERVER))
        .containsExactlyInAnyOrder("pkg.KeyListener", "pkg.MouseListener");
  }

  @Test
  void flagsDecoratorForClassExtendingAndWrappingTheSameType(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Component.java",
            """
            package pkg;
            public abstract class Component { public abstract void render(); }
            """)
        .write(
            "pkg/BorderDecorator.java",
            """
            package pkg;
            public class BorderDecorator extends Component {
              private Component wrapped;
              public void render() { wrapped.render(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance dec = found.get(0);
    assertThat(dec.type()).isEqualTo(PatternType.DECORATOR);
    assertThat(dec.classesFor(PatternRole.DECORATOR)).containsExactly("pkg.BorderDecorator");
    assertThat(dec.classesFor(PatternRole.COMPONENT)).containsExactly("pkg.Component");
  }

  @Test
  void flagsAdapterForClassImplementingTargetAndWrappingAnUnrelatedType(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/MediaPlayer.java",
            """
            package pkg;
            public interface MediaPlayer { void play(); }
            """)
        .write(
            "pkg/LegacyPlayer.java",
            """
            package pkg;
            public class LegacyPlayer { void playLegacy() {} }
            """)
        .write(
            "pkg/MediaAdapter.java",
            """
            package pkg;
            public class MediaAdapter implements MediaPlayer {
              private LegacyPlayer legacy;
              public void play() { legacy.playLegacy(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    List<PatternInstance> adapters =
        found.stream().filter(p -> p.type() == PatternType.ADAPTER).toList();
    assertThat(adapters).hasSize(1);
    PatternInstance adapter = adapters.get(0);
    assertThat(adapter.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.MediaAdapter");
    assertThat(adapter.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.LegacyPlayer");
  }

  @Test
  void detectWithContextListsClassesWhoseSupertypesAreAllExternal(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg;\npublic interface Target { void go(); }\n")
        .write("pkg/Project.java", "package pkg;\npublic class Project implements Target { public void go() {} }\n")
        .write("pkg/Task.java", "package pkg;\npublic class Task implements Runnable { public void run() {} }\n")
        .write("pkg/Plain.java", "package pkg;\npublic class Plain {}\n");

    PatternDetector.Detection d = detector.detectWithContext(tempDir);

    assertThat(d.externalOnlySupertypes()).containsExactly("pkg.Task");
    assertThat(d.filesSeen()).isEqualTo(4);
    assertThat(d.filesParsed()).isEqualTo(4);
  }

  @Test
  void doesNotFlagAdapterWhenWrappedFieldIsTheSameTypeAsTheSupertype(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Component.java",
            """
            package pkg;
            public abstract class Component { public abstract void render(); }
            """)
        .write(
            "pkg/BorderDecorator2.java",
            """
            package pkg;
            public class BorderDecorator2 extends Component {
              private Component wrapped;
              public void render() { wrapped.render(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.ADAPTER)).isEmpty();
  }

  @Test
  void flagsStrategyForContextWithFieldOfAbstractTypeAndMultipleImplementors(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/SortStrategy.java",
            """
            package pkg;
            public interface SortStrategy { void sort(int[] arr); }
            """)
        .write(
            "pkg/BubbleSort.java",
            """
            package pkg;
            public class BubbleSort implements SortStrategy { public void sort(int[] arr) {} }
            """)
        .write(
            "pkg/QuickSort.java",
            """
            package pkg;
            public class QuickSort implements SortStrategy { public void sort(int[] arr) {} }
            """)
        .write(
            "pkg/Sorter.java",
            """
            package pkg;
            public class Sorter {
              private SortStrategy strategy;
              public Sorter(SortStrategy s) { this.strategy = s; }
              public void run(int[] a) { strategy.sort(a); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance strat = found.get(0);
    assertThat(strat.type()).isEqualTo(PatternType.STRATEGY);
    assertThat(strat.classesFor(PatternRole.CONTEXT)).containsExactly("pkg.Sorter");
    assertThat(strat.classesFor(PatternRole.STRATEGY_IFACE)).containsExactly("pkg.SortStrategy");
    assertThat(strat.classesFor(PatternRole.CONCRETE_STRATEGY))
        .containsExactlyInAnyOrder("pkg.BubbleSort", "pkg.QuickSort");
  }

  @Test
  void doesNotFlagStrategyWhenContextExtendsStrategyType(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Handler.java",
            """
            package pkg;
            public interface Handler { void handle(); }
            """)
        .write(
            "pkg/DefaultHandler.java",
            """
            package pkg;
            public class DefaultHandler implements Handler { public void handle() {} }
            """)
        .write(
            "pkg/SpecialHandler.java",
            """
            package pkg;
            public class SpecialHandler implements Handler { public void handle() {} }
            """)
        .write(
            "pkg/ConcreteHandler.java",
            """
            package pkg;
            public class ConcreteHandler extends DefaultHandler {
              private Handler delegate;
              public ConcreteHandler(Handler h) { this.delegate = h; }
              public void handle() {}
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().anyMatch(p -> p.type() == PatternType.STRATEGY)).isFalse();
  }

  @Test
  void flagsFacadeForClassWithHighInstabilityAndDelegatingMethods(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture fixture = StructuralFixture.create(tempDir);
    for (String sub : List.of("Engine", "Transmission", "Brakes", "Lights", "Radio")) {
      fixture.write(
          "pkg/" + sub + ".java",
          "package pkg; public class " + sub + " { public void on() {} public void off() {} }");
    }
    fixture.write(
        "pkg/CarFacade.java",
        """
        package pkg;
        public class CarFacade {
          private Engine engine;
          private Transmission transmission;
          private Brakes brakes;
          private Lights lights;
          private Radio radio;
          public void startCar() { engine.on(); }
          public void shiftUp() { transmission.on(); }
          public void brake() { brakes.on(); }
          public void lightsOn() { lights.on(); }
          public void music() { radio.on(); }
          public void drive() { engine.on(); transmission.on(); }
        }
        """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    PatternInstance fac = found.get(0);
    assertThat(fac.type()).isEqualTo(PatternType.FACADE);
    assertThat(fac.classesFor(PatternRole.FACADE)).containsExactly("pkg.CarFacade");
    assertThat(fac.classesFor(PatternRole.SUBSYSTEM))
        .containsExactlyInAnyOrder(
            "pkg.Engine", "pkg.Transmission", "pkg.Brakes", "pkg.Lights", "pkg.Radio");
  }

  @Test
  void doesNotFlagFacadeOverFewerThanFiveSubsystemClasses(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Engine.java", "package pkg; public class Engine { public void on() {} }")
        .write("pkg/Gear.java", "package pkg; public class Gear { public void on() {} }")
        .write(
            "pkg/Car.java",
            """
            package pkg;
            public class Car {
              private Engine engine;
              private Gear gear;
              public void a() { engine.on(); }
              public void b() { engine.on(); }
              public void c() { gear.on(); }
              public void d() { gear.on(); }
              public void e() { engine.on(); }
            }
            """);

    assertThat(detector.detect(tempDir)).isEmpty();
  }

  @Test
  void singletonDetectionIsRenameBlind(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/C1.java",
            """
            package pkg;
            public class C1 {
              private static final C1 i = new C1();
              private C1() {}
              public static C1 get() { return i; }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).type()).isEqualTo(PatternType.SINGLETON);
  }

  @Test
  void decoratorDetectionIsRenameBlind(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/C1.java",
            """
            package pkg;
            public abstract class C1 { public abstract void m(); }
            """)
        .write(
            "pkg/C2.java",
            """
            package pkg;
            public class C2 extends C1 {
              private C1 c1;
              public void m() { c1.m(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).type()).isEqualTo(PatternType.DECORATOR);
  }

  @Test
  void flagsBridgeForAbstractHolderWithImplementorFieldAndMultipleConcreteImplementors(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/RenderingApi.java",
            """
            package pkg;
            public interface RenderingApi { void drawCircle(); }
            """)
        .write(
            "pkg/OpenGlApi.java",
            """
            package pkg;
            public class OpenGlApi implements RenderingApi { public void drawCircle() {} }
            """)
        .write(
            "pkg/DirectXApi.java",
            """
            package pkg;
            public class DirectXApi implements RenderingApi { public void drawCircle() {} }
            """)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              public Shape(RenderingApi api) { this.api = api; }
              public abstract void draw();
            }
            """)
        .write(
            "pkg/Circle.java",
            """
            package pkg;
            public class Circle extends Shape {
              public Circle(RenderingApi api) { super(api); }
              public void draw() { api.drawCircle(); }
              public void resize() { api.drawCircle(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.BRIDGE)).hasSize(1);
    PatternInstance bridge =
        found.stream().filter(p -> p.type() == PatternType.BRIDGE).findFirst().orElseThrow();
    assertThat(bridge.classesFor(PatternRole.ABSTRACTION)).containsExactly("pkg.Shape");
    assertThat(bridge.classesFor(PatternRole.REFINED_ABSTRACTION)).containsExactly("pkg.Circle");
    assertThat(bridge.classesFor(PatternRole.IMPLEMENTOR)).containsExactly("pkg.RenderingApi");
    assertThat(bridge.classesFor(PatternRole.CONCRETE_IMPLEMENTOR))
        .containsExactlyInAnyOrder("pkg.OpenGlApi", "pkg.DirectXApi");
  }

  @Test
  void flagsBridgeForConcreteHolderThatHasSubclasses(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/RenderingApi2.java",
            """
            package pkg;
            public interface RenderingApi2 { void drawCircle(); }
            """)
        .write(
            "pkg/OpenGlApi2.java",
            """
            package pkg;
            public class OpenGlApi2 implements RenderingApi2 { public void drawCircle() {} }
            """)
        .write(
            "pkg/DirectXApi2.java",
            """
            package pkg;
            public class DirectXApi2 implements RenderingApi2 { public void drawCircle() {} }
            """)
        .write(
            "pkg/Shape2.java",
            """
            package pkg;
            public class Shape2 {
              protected RenderingApi2 api;
              public Shape2(RenderingApi2 api) { this.api = api; }
              public void draw() { api.drawCircle(); }
              public void resize() { api.drawCircle(); }
            }
            """)
        .write(
            "pkg/Circle2.java",
            """
            package pkg;
            public class Circle2 extends Shape2 {
              public Circle2(RenderingApi2 api) { super(api); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.BRIDGE)).hasSize(1);
    assertThat(
            found.stream()
                .filter(p -> p.type() == PatternType.BRIDGE)
                .findFirst()
                .orElseThrow()
                .classesFor(PatternRole.ABSTRACTION))
        .containsExactly("pkg.Shape2");
  }

  @Test
  void doesNotFlagBridgeWhenHolderIsConcreteWithNoSubclasses(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/SortStrategy3.java",
            """
            package pkg;
            public interface SortStrategy3 { void sort(int[] arr); }
            """)
        .write(
            "pkg/BubbleSort3.java",
            """
            package pkg;
            public class BubbleSort3 implements SortStrategy3 { public void sort(int[] arr) {} }
            """)
        .write(
            "pkg/QuickSort3.java",
            """
            package pkg;
            public class QuickSort3 implements SortStrategy3 { public void sort(int[] arr) {} }
            """)
        .write(
            "pkg/Sorter3.java",
            """
            package pkg;
            public class Sorter3 {
              private SortStrategy3 strategy;
              public Sorter3(SortStrategy3 s) { this.strategy = s; }
              public void run(int[] a) { strategy.sort(a); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().anyMatch(p -> p.type() == PatternType.STRATEGY)).isTrue();
    assertThat(found.stream().anyMatch(p -> p.type() == PatternType.BRIDGE)).isFalse();
  }

  @Test
  void flagsFlyweightForClassWithMapFieldAndComputeIfAbsent(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Glyph.java",
            """
            package pkg;
            public class Glyph { public Glyph(char c) {} }
            """)
        .write(
            "pkg/GlyphFactory.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.HashMap;
            public class GlyphFactory {
              private Map<Character, Glyph> cache = new HashMap<>();
              public Glyph get(char c) {
                return cache.computeIfAbsent(c, k -> new Glyph(k));
              }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.FLYWEIGHT)).hasSize(1);
    PatternInstance fw =
        found.stream().filter(p -> p.type() == PatternType.FLYWEIGHT).findFirst().orElseThrow();
    assertThat(fw.classesFor(PatternRole.FLYWEIGHT_FACTORY)).containsExactly("pkg.GlyphFactory");
    assertThat(fw.classesFor(PatternRole.CONCRETE_FLYWEIGHT)).containsExactly("pkg.Glyph");
  }

  @Test
  void flagsFlyweightForClassWithContainsKeyAndPutCalls(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Glyph2.java",
            """
            package pkg;
            public class Glyph2 { public Glyph2(char c) {} }
            """)
        .write(
            "pkg/GlyphFactory2.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.concurrent.ConcurrentHashMap;
            public class GlyphFactory2 {
              private Map<Character, Glyph2> cache = new ConcurrentHashMap<>();
              public Glyph2 get(char c) {
                if (!cache.containsKey(c)) {
                  cache.put(c, new Glyph2(c));
                }
                return cache.get(c);
              }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.FLYWEIGHT)).hasSize(1);
    assertThat(
            found.stream()
                .filter(p -> p.type() == PatternType.FLYWEIGHT)
                .findFirst()
                .orElseThrow()
                .classesFor(PatternRole.CONCRETE_FLYWEIGHT))
        .containsExactly("pkg.Glyph2");
  }

  @Test
  void doesNotFlagFlyweightWhenMapFieldIsNeverUsedAsACache(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Glyph3.java",
            """
            package pkg;
            public class Glyph3 { public Glyph3(char c) {} }
            """)
        .write(
            "pkg/GlyphHolder.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.HashMap;
            public class GlyphHolder {
              private Map<Character, Glyph3> cache = new HashMap<>();
              public int size() { return 0; }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().anyMatch(p -> p.type() == PatternType.FLYWEIGHT)).isFalse();
  }

  @Test
  void flagsFlyweightWhenValueTypeItselfIsGeneric(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Glyph4.java",
            """
            package pkg;
            public class Glyph4 { public Glyph4(char c) {} }
            """)
        .write(
            "pkg/GlyphHolder2.java",
            """
            package pkg;
            public class GlyphHolder2<T> { public GlyphHolder2(T t) {} }
            """)
        .write(
            "pkg/GlyphFactory3.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.HashMap;
            public class GlyphFactory3 {
              private Map<Character, GlyphHolder2<Glyph4>> cache = new HashMap<>();
              public GlyphHolder2<Glyph4> get(char c) {
                return cache.computeIfAbsent(c, k -> new GlyphHolder2<>(new Glyph4(k)));
              }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().filter(p -> p.type() == PatternType.FLYWEIGHT)).hasSize(1);
    assertThat(
            found.stream()
                .filter(p -> p.type() == PatternType.FLYWEIGHT)
                .findFirst()
                .orElseThrow()
                .classesFor(PatternRole.CONCRETE_FLYWEIGHT))
        .containsExactly("pkg.GlyphHolder2");
  }

  @Test
  void doesNotFlagFlyweightWhenValueTypeIsUnresolved(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/StringCache.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.HashMap;
            public class StringCache {
              private Map<String, String> cache = new HashMap<>();
              public String get(String key) {
                return cache.computeIfAbsent(key, k -> k.toUpperCase());
              }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found.stream().anyMatch(p -> p.type() == PatternType.FLYWEIGHT)).isFalse();
  }

  // ---- regression tests from detector review probes ----

  private static List<PatternInstance> ofType(List<PatternInstance> found, PatternType type) {
    return found.stream().filter(p -> p.type() == type).toList();
  }

  @Test
  void flagsDecoratorOverAnInterfaceInsideAPackage(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("shapes/Shape.java", "package shapes; public interface Shape { void draw(); }")
        .write(
            "shapes/Border.java",
            """
            package shapes;
            public class Border implements Shape {
              private final Shape inner;
              public Border(Shape inner) { this.inner = inner; }
              public void draw() { inner.draw(); }
            }
            """);

    List<PatternInstance> decorators = ofType(detector.detect(tempDir), PatternType.DECORATOR);

    assertThat(decorators).hasSize(1);
    assertThat(decorators.get(0).classesFor(PatternRole.DECORATOR))
        .containsExactly("shapes.Border");
    assertThat(decorators.get(0).classesFor(PatternRole.COMPONENT)).containsExactly("shapes.Shape");
  }

  @Test
  void doesNotFlagDecoratorOverATypeOutsideTheProject(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "jobs/Task.java",
            """
            package jobs;
            public class Task implements Runnable {
              private Runnable next;
              public void run() { next.run(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.DECORATOR)).isEmpty();
  }

  @Test
  void doesNotFlagDecoratorThatNeverDelegatesUnderTheSameName(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Node.java", "package pkg; public interface Node { void visit(); int size(); }")
        .write(
            "pkg/Leaf.java",
            """
            package pkg;
            public class Leaf implements Node {
              private Node parent;
              public void visit() {}
              public int size() { return 1; }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.DECORATOR)).isEmpty();
  }

  @Test
  void doesNotFlagSingletonForValueClassWithStaticFactory(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Money.java",
            """
            package pkg;
            public final class Money {
              public static final Money ZERO = new Money(0);
              private final long cents;
              private Money(long cents) { this.cents = cents; }
              public static Money of(long cents) { return new Money(cents); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.SINGLETON)).isEmpty();
  }

  @Test
  void flagsSingletonForLazyHolderAndSingleConstantEnum(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Registry.java",
            """
            package pkg;
            public final class Registry {
              private Registry() {}
              private static final class Holder { static final Registry INSTANCE = new Registry(); }
              public static Registry get() { return Holder.INSTANCE; }
            }
            """)
        .write(
            "pkg/Clock.java",
            "package pkg; public enum Clock { INSTANCE; long now() { return 0; } }");

    List<PatternInstance> singletons = ofType(detector.detect(tempDir), PatternType.SINGLETON);

    assertThat(singletons)
        .flatExtracting(p -> p.classesFor(PatternRole.INSTANCE_HOLDER))
        .containsExactlyInAnyOrder("pkg.Registry", "pkg.Clock");
  }

  @Test
  void resolvesTheImportedTypeWhenTwoPackagesShareASimpleName(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("a/Listener.java", "package a; public class Listener {}")
        .write("b/Listener.java", "package b; public interface Listener { void on(); }")
        .write("b/L1.java", "package b; class L1 implements Listener { public void on() {} }")
        .write("b/L2.java", "package b; class L2 implements Listener { public void on() {} }")
        .write(
            "c/Ctx.java",
            """
            package c;
            import b.Listener;
            public class Ctx {
              private Listener listener;
              void fire() { listener.on(); }
            }
            """);

    List<PatternInstance> strategies = ofType(detector.detect(tempDir), PatternType.STRATEGY);

    assertThat(strategies).hasSize(1);
    assertThat(strategies.get(0).classesFor(PatternRole.STRATEGY_IFACE))
        .containsExactly("b.Listener");
    assertThat(strategies.get(0).classesFor(PatternRole.CONCRETE_STRATEGY))
        .containsExactlyInAnyOrder("b.L1", "b.L2");
  }

  @Test
  void ignoresTestAndBenchmarkSources(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Clock.java", "package pkg; public interface Clock { long now(); }")
        .write(
            "pkg/SystemClock.java",
            """
            package pkg;
            public class SystemClock implements Clock { public long now() { return 0; } }
            """)
        .write(
            "pkg/Svc.java",
            """
            package pkg;
            public class Svc { private Clock clock; long t() { return clock.now(); } }
            """);
    Path fake = tempDir.resolve("src/test/java/pkg/FakeClock.java");
    Files.createDirectories(fake.getParent());
    Files.writeString(
        fake,
        "package pkg; public class FakeClock implements Clock { public long now() { return 1; } }");
    Path bench = tempDir.resolve("src/jmh/java/pkg/Bench.java");
    Files.createDirectories(bench.getParent());
    Files.writeString(
        bench, "package pkg; class Bench implements Clock { public long now() { return 2; } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY)).isEmpty();
  }

  @Test
  void resolvesGenericFieldTypes(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Cmp.java", "package pkg; public interface Cmp<T> { int cmp(T a, T b); }")
        .write(
            "pkg/Asc.java",
            """
            package pkg;
            public class Asc implements Cmp<String> {
              public int cmp(String a, String b) { return 0; }
            }
            """)
        .write(
            "pkg/Desc.java",
            """
            package pkg;
            public class Desc implements Cmp<String> {
              public int cmp(String a, String b) { return 0; }
            }
            """)
        .write(
            "pkg/Sorter.java",
            """
            package pkg;
            public class Sorter {
              private Cmp<String> cmp;
              int order(String a, String b) { return cmp.cmp(a, b); }
            }
            """);

    List<PatternInstance> strategies = ofType(detector.detect(tempDir), PatternType.STRATEGY);

    assertThat(strategies).hasSize(1);
    assertThat(strategies.get(0).classesFor(PatternRole.STRATEGY_IFACE)).containsExactly("pkg.Cmp");
  }

  @Test
  void doesNotFlagStrategyWhenContextNeverInvokesTheField(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/S.java", "package pkg; public interface S { void go(); }")
        .write("pkg/A.java", "package pkg; public class A implements S { public void go() {} }")
        .write("pkg/B.java", "package pkg; public class B implements S { public void go() {} }")
        .write("pkg/Holder.java", "package pkg; class Holder { S s; S get() { return s; } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY)).isEmpty();
  }

  @Test
  void countsEnumAndAnonymousImplementors(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Op.java", "package pkg; public interface Op { int apply(int x); }")
        .write(
            "pkg/Basic.java",
            """
            package pkg;
            public enum Basic implements Op {
              INC { public int apply(int x) { return x + 1; } },
              DEC { public int apply(int x) { return x - 1; } };
            }
            """)
        .write(
            "pkg/Calc.java",
            """
            package pkg;
            public class Calc {
              private Op op = new Op() { public int apply(int x) { return x * 2; } };
              int run(int x) { return op.apply(x); }
            }
            """);

    List<PatternInstance> strategies = ofType(detector.detect(tempDir), PatternType.STRATEGY);

    assertThat(strategies).hasSize(1);
    assertThat(strategies.get(0).classesFor(PatternRole.CONCRETE_STRATEGY))
        .containsExactlyInAnyOrder("pkg.Basic", "pkg.Calc$1");
  }

  @Test
  void observerDetectionIsBlindToMethodNames(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/C1.java", "package pkg; public interface C1 { void m1(); }")
        .write("pkg/C2.java", "package pkg; public class C2 implements C1 { public void m1() {} }")
        .write("pkg/C3.java", "package pkg; public class C3 implements C1 { public void m1() {} }")
        .write(
            "pkg/C4.java",
            """
            package pkg;
            import java.util.ArrayList;
            import java.util.List;
            public class C4 {
              private final List<C1> f = new ArrayList<>();
              public void m2(C1 x) { f.add(x); }
              public void m3() { this.f.forEach(C1::m1); }
            }
            """);

    List<PatternInstance> observers = ofType(detector.detect(tempDir), PatternType.OBSERVER);

    assertThat(observers).hasSize(1);
    assertThat(observers.get(0).classesFor(PatternRole.SUBJECT)).containsExactly("pkg.C4");
  }

  @Test
  void doesNotFlagObserverWhenTheCollectionIsNeverIteratedAndInvoked(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/L.java", "package pkg; public interface L { void on(); }")
        .write("pkg/L1.java", "package pkg; public class L1 implements L { public void on() {} }")
        .write("pkg/L2.java", "package pkg; public class L2 implements L { public void on() {} }")
        .write(
            "pkg/Bag.java",
            """
            package pkg;
            import java.util.List;
            public class Bag {
              private List<L> items;
              public void addItem(L l) { items.add(l); }
              public void notifyAll(int n) { System.out.println(items.size()); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER)).isEmpty();
  }

  @Test
  void doesNotFlagStaticFactoryAsFactoryMethod(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Shape.java", "package pkg; public interface Shape {}")
        .write("pkg/Circle.java", "package pkg; public class Circle implements Shape {}")
        .write(
            "pkg/Shapes.java",
            """
            package pkg;
            public class Shapes { public static Shape circle() { return new Circle(); } }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.FACTORY_METHOD)).isEmpty();
  }

  @Test
  void flagsTemplateMethodCallingItsHookThroughThis(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Job.java",
            """
            package pkg;
            public abstract class Job {
              public final void run() { this.step(); }
              protected abstract void step();
            }
            """)
        .write("pkg/Real.java", "package pkg; class Real extends Job { protected void step() {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD)).hasSize(1);
  }

  @Test
  void flagsAdapterCallingItsAdapteeThroughThis(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { void old() {} }")
        .write(
            "pkg/Adapter.java",
            """
            package pkg;
            public class Adapter implements Target {
              private Legacy legacy;
              public void request() { this.legacy.old(); }
            }
            """);

    List<PatternInstance> adapters = ofType(detector.detect(tempDir), PatternType.ADAPTER);

    assertThat(adapters).hasSize(1);
    assertThat(adapters.get(0).classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy");
  }

  // ---- Shapes taken from real code (Netty, Commons, Gson) ----

  /** Netty's Channel.Unsafe hierarchy: member types inherited from supertypes (JLS §8.5). */
  @Test
  void resolvesMemberTypesInheritedFromSupertypes(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Channel.java",
            "package pkg; public interface Channel { interface Unsafe { void flush(); } }")
        .write(
            "pkg/AbstractChannel.java",
            """
            package pkg;
            public abstract class AbstractChannel implements Channel {
              private final Unsafe unsafe = newUnsafe();
              protected abstract AbstractUnsafe newUnsafe();
              public Unsafe unsafe() { return unsafe; }
              public void close() { unsafe().flush(); }
              protected abstract class AbstractUnsafe implements Unsafe {
                public void flush() {}
              }
            }
            """)
        .write(
            "pkg/nio/AbstractNioChannel.java",
            """
            package pkg.nio;
            import pkg.AbstractChannel;
            public abstract class AbstractNioChannel extends AbstractChannel {
              public interface NioUnsafe extends Unsafe { void read(); }
              protected abstract class AbstractNioUnsafe extends AbstractUnsafe
                  implements NioUnsafe {
                public void read() {}
              }
            }
            """)
        .write(
            "pkg/nio/NioByteChannel.java",
            """
            package pkg.nio;
            public class NioByteChannel extends AbstractNioChannel {
              @Override
              protected AbstractNioUnsafe newUnsafe() { return new NioByteUnsafe(); }
              public void write() { unsafe().flush(); }
              protected class NioByteUnsafe extends AbstractNioUnsafe {}
            }
            """)
        .write(
            "pkg/nio/NioMessageChannel.java",
            """
            package pkg.nio;
            public class NioMessageChannel extends AbstractNioChannel {
              @Override
              protected AbstractNioUnsafe newUnsafe() { return new NioMessageUnsafe(); }
              protected class NioMessageUnsafe extends AbstractNioUnsafe {}
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(ofType(found, PatternType.FACTORY_METHOD))
        .anySatisfy(
            f -> {
              assertThat(f.classesFor(PatternRole.CREATOR))
                  .containsExactly("pkg.nio.NioByteChannel");
              assertThat(f.classesFor(PatternRole.PRODUCT))
                  .containsExactly("pkg.nio.AbstractNioChannel.AbstractNioUnsafe");
              assertThat(f.classesFor(PatternRole.CONCRETE_PRODUCT))
                  .containsExactly("pkg.nio.NioByteChannel.NioByteUnsafe");
            });
    // The abstraction's subclass reaches the implementor through the unsafe() accessor.
    assertThat(ofType(found, PatternType.BRIDGE))
        .anySatisfy(
            b -> {
              assertThat(b.classesFor(PatternRole.ABSTRACTION))
                  .containsExactly("pkg.AbstractChannel");
              assertThat(b.classesFor(PatternRole.IMPLEMENTOR))
                  .containsExactly("pkg.Channel.Unsafe");
              assertThat(b.classesFor(PatternRole.REFINED_ABSTRACTION))
                  .containsExactlyInAnyOrder(
                      "pkg.nio.AbstractNioChannel",
                      "pkg.nio.NioByteChannel",
                      "pkg.nio.NioMessageChannel");
              // AbstractUnsafe/AbstractNioUnsafe are abstract and NioUnsafe is an interface.
              assertThat(b.classesFor(PatternRole.CONCRETE_IMPLEMENTOR))
                  .containsExactlyInAnyOrder(
                      "pkg.nio.NioByteChannel.NioByteUnsafe",
                      "pkg.nio.NioMessageChannel.NioMessageUnsafe");
            });
  }

  /** Commons Collections' NotPredicate: the Component is reached through an abstract base. */
  @Test
  void flagsDecoratorWhoseComponentIsAnIndirectSupertype(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Predicate.java",
            "package pkg; public interface Predicate<T> { boolean test(T t); }")
        .write(
            "pkg/AbstractPredicate.java",
            "package pkg; public abstract class AbstractPredicate<T> implements Predicate<T> {}")
        .write(
            "pkg/PredicateDecorator.java",
            "package pkg; public interface PredicateDecorator<T> extends Predicate<T> {}")
        .write(
            "pkg/NotPredicate.java",
            """
            package pkg;
            public final class NotPredicate<T> extends AbstractPredicate<T>
                implements PredicateDecorator<T> {
              private final Predicate<? super T> iPredicate;
              public NotPredicate(Predicate<? super T> p) { iPredicate = p; }
              public boolean test(T t) { return !iPredicate.test(t); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(ofType(found, PatternType.DECORATOR))
        .singleElement()
        .satisfies(
            d -> {
              assertThat(d.classesFor(PatternRole.DECORATOR)).containsExactly("pkg.NotPredicate");
              assertThat(d.classesFor(PatternRole.COMPONENT)).containsExactly("pkg.Predicate");
            });
    assertThat(ofType(found, PatternType.ADAPTER)).isEmpty();
  }

  /** Netty's DefaultSelectStrategy: the instance field is typed as the interface. */
  @Test
  void flagsSingletonWhoseInstanceFieldIsTypedAsItsInterface(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/SelectStrategy.java", "package pkg; public interface SelectStrategy { int s(); }")
        .write(
            "pkg/DefaultSelectStrategy.java",
            """
            package pkg;
            final class DefaultSelectStrategy implements SelectStrategy {
              static final SelectStrategy INSTANCE = new DefaultSelectStrategy();
              private DefaultSelectStrategy() {}
              public int s() { return 0; }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.SINGLETON))
        .singleElement()
        .satisfies(
            s ->
                assertThat(s.classesFor(PatternRole.INSTANCE_HOLDER))
                    .containsExactly("pkg.DefaultSelectStrategy"));
  }

  /** Commons Lang's StrSubstitutor: the strategy is read through a getter into a local. */
  @Test
  void flagsStrategyInvokedThroughAGetterAndALocal(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Matcher.java",
            """
            package pkg;
            public abstract class Matcher {
              public abstract int isMatch(char[] b, int pos);
              static final class CharMatcher extends Matcher {
                public int isMatch(char[] b, int pos) { return 1; }
              }
              static final class NoMatcher extends Matcher {
                public int isMatch(char[] b, int pos) { return 0; }
              }
            }
            """)
        .write(
            "pkg/Substitutor.java",
            """
            package pkg;
            public class Substitutor {
              private Matcher prefixMatcher;
              public Matcher getVariablePrefixMatcher() { return prefixMatcher; }
              int substitute(char[] chars) {
                final Matcher pfx = getVariablePrefixMatcher();
                return pfx.isMatch(chars, 0);
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY))
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.classesFor(PatternRole.CONTEXT)).containsExactly("pkg.Substitutor");
              assertThat(s.classesFor(PatternRole.CONCRETE_STRATEGY))
                  .containsExactlyInAnyOrder("pkg.Matcher.CharMatcher", "pkg.Matcher.NoMatcher");
            });
  }

  /** Commons IO's FileAlterationObserver: the observer interface has no in-project implementor. */
  @Test
  void flagsObserverWhoseInterfaceOnlyClientsImplement(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Listener.java", "package pkg; public interface Listener { void onCreate(); }")
        .write(
            "pkg/Monitor.java",
            """
            package pkg;
            import java.util.List;
            import java.util.concurrent.CopyOnWriteArrayList;
            public class Monitor {
              private final List<Listener> listeners = new CopyOnWriteArrayList<>();
              public void addListener(final Listener listener) {
                if (listener != null) { listeners.add(listener); }
              }
              void check() { listeners.forEach(l -> l.onCreate()); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER))
        .singleElement()
        .satisfies(
            o -> {
              assertThat(o.classesFor(PatternRole.SUBJECT)).containsExactly("pkg.Monitor");
              assertThat(o.classesFor(PatternRole.CONCRETE_OBSERVER)).isEmpty();
            });
  }

  /** Commons IO's AndFileFilter: a Composite over its own interface is not an Observer. */
  @Test
  void doesNotFlagObserverForACompositeOverItsOwnType(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Filter.java", "package pkg; public interface Filter { boolean accept(); }")
        .write(
            "pkg/Yes.java",
            "package pkg; class Yes implements Filter { public boolean accept() { return true; } }")
        .write(
            "pkg/No.java",
            "package pkg; class No implements Filter { public boolean accept() { return false; } }")
        .write(
            "pkg/AndFilter.java",
            """
            package pkg;
            import java.util.ArrayList;
            import java.util.List;
            public class AndFilter implements Filter {
              private final List<Filter> filters = new ArrayList<>();
              public void addFilter(Filter f) { filters.add(f); }
              public boolean accept() {
                for (Filter f : filters) { if (!f.accept()) { return false; } }
                return true;
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER)).isEmpty();
  }

  /** Commons Lang's FastDatePrinter: a rule list the class builds itself is not an Observer. */
  @Test
  void doesNotFlagObserverForARuleListWithoutRegistration(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Printer.java",
            """
            package pkg;
            public class Printer {
              private interface Rule { void appendTo(StringBuilder b); }
              private static final class Literal implements Rule {
                public void appendTo(StringBuilder b) { b.append('-'); }
              }
              private static final class Digits implements Rule {
                public void appendTo(StringBuilder b) { b.append(1); }
              }
              private final Rule[] rules;
              public Printer() { rules = new Rule[] {new Digits(), new Literal(), new Digits()}; }
              public String format() {
                StringBuilder b = new StringBuilder();
                for (Rule rule : rules) { rule.appendTo(b); }
                return b.toString();
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER)).isEmpty();
  }

  /** Netty's testsuite/example/microbench, Guava's guava-tests, Caffeine's src/*Test. */
  @Test
  void ignoresNonProductionModules(@TempDir Path tempDir) throws IOException {
    String singleton =
        "package pkg; public class %s { static final %s I = new %s(); private %s() {} }";
    for (String path :
        List.of(
            "testsuite-http2/src/main/java/pkg/A.java",
            "example/src/main/java/pkg/B.java",
            "guava-tests/pkg/C.java",
            "javaparser-symbol-solver-testing/src/main/java/pkg/D.java",
            "caffeine/src/eclipseTest/java/pkg/E.java",
            "core/src/main/java/pkg/contest/Kept.java",
            "core/src/main/java/pkg/examples/Shipped.java",
            "core/src/main/java/pkg/TestSupport.java")) {
      Path file = tempDir.resolve(path);
      String name = file.getFileName().toString().replace(".java", "");
      String pkg =
          path.contains("/contest/")
              ? "pkg.contest"
              : path.contains("/examples/") ? "pkg.examples" : "pkg";
      Files.createDirectories(file.getParent());
      Files.writeString(
          file,
          singleton
              .replace("package pkg;", "package " + pkg + ";")
              .formatted(name, name, name, name));
    }

    assertThat(ofType(detector.detect(tempDir), PatternType.SINGLETON))
        .flatMap(s -> s.classesFor(PatternRole.INSTANCE_HOLDER))
        .containsExactlyInAnyOrder("pkg.contest.Kept", "pkg.examples.Shipped", "pkg.TestSupport");
  }

  // ---- Review findings on the round-2 changes ----

  /** JLS §6.3: a class's own member types are not in scope in its extends/implements clause. */
  @Test
  void resolvesTheHeaderOutsideTheClassesOwnMembers(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Callback.java", "package pkg; public interface Callback { void call(); }")
        .write(
            "pkg/Foo.java",
            """
            package pkg;
            public class Foo implements Callback {
              interface Callback {}
              public void call() {}
            }
            """)
        .write(
            "pkg/Bar.java", "package pkg; class Bar implements Callback { public void call() {} }")
        .write(
            "pkg/Ctx.java",
            "package pkg; class Ctx { private Callback cb; void run() { cb.call(); } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY))
        .singleElement()
        .satisfies(
            s ->
                assertThat(s.classesFor(PatternRole.CONCRETE_STRATEGY))
                    .containsExactlyInAnyOrder("pkg.Foo", "pkg.Bar"));
  }

  /** A qualified name's later segment may be a member type inherited by the segment before it. */
  @Test
  void resolvesAQualifiedNameThroughAnInheritedMemberType(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Channel.java",
            "package pkg; public interface Channel { interface Unsafe { void flush(); } }")
        .write(
            "pkg/AbstractChannel.java",
            "package pkg; public abstract class AbstractChannel implements Channel {}")
        .write(
            "pkg/U1.java",
            "package pkg; class U1 implements Channel.Unsafe { public void flush() {} }")
        .write(
            "pkg/U2.java",
            "package pkg; class U2 implements Channel.Unsafe { public void flush() {} }")
        .write(
            "pkg/Ctx.java",
            "package pkg; class Ctx { private AbstractChannel.Unsafe u; void f() { u.flush(); } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY))
        .singleElement()
        .satisfies(
            s ->
                assertThat(s.classesFor(PatternRole.STRATEGY_IFACE))
                    .containsExactly("pkg.Channel.Unsafe"));
  }

  /** Netty's ChannelFutureListener: the notified method is declared on a super-interface. */
  @Test
  void flagsObserverNotifyingThroughAnInheritedInterfaceMethod(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Base.java", "package pkg; public interface Base<T> { void on(T t); }")
        .write("pkg/Lst.java", "package pkg; public interface Lst extends Base<String> {}")
        .write(
            "pkg/Subject.java",
            """
            package pkg;
            import java.util.ArrayList;
            import java.util.List;
            public class Subject {
              private final List<Lst> ls = new ArrayList<>();
              public void register(Lst l) { ls.add(l); }
              void fire() { for (Lst l : ls) { l.on("x"); } }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER)).hasSize(1);
  }

  @Test
  void flagsObserverRegisteringIntoAnArrayAndNotifyingByIndex(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/L.java", "package pkg; public interface L { void ping(); }")
        .write(
            "pkg/Arr.java",
            """
            package pkg;
            public class Arr {
              private L[] ls = new L[4];
              private int n;
              public void add(L l) { ls[n++] = l; }
              void fire() { for (int i = 0; i < n; i++) { ls[i].ping(); } }
            }
            """)
        .write(
            "pkg/Lst.java",
            """
            package pkg;
            import java.util.ArrayList;
            import java.util.List;
            public class Lst {
              private final List<L> ls = new ArrayList<>();
              public void add(L l) { ls.add(l); }
              void fire() { for (int i = 0; i < ls.size(); i++) { ls.get(i).ping(); } }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER))
        .flatMap(o -> o.classesFor(PatternRole.SUBJECT))
        .containsExactlyInAnyOrder("pkg.Arr", "pkg.Lst");
  }

  @Test
  void doesNotFlagObserverWhoseOnlyRegistrationIsPrivate(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/L.java", "package pkg; public interface L { void ping(); }")
        .write(
            "pkg/Subject.java",
            """
            package pkg;
            import java.util.ArrayList;
            import java.util.List;
            public class Subject {
              private final List<L> ls = new ArrayList<>();
              private void add(L l) { ls.add(l); }
              void fire() { for (L l : ls) { l.ping(); } }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.OBSERVER)).isEmpty();
  }

  @Test
  void flagsStrategyInvokedThroughALocalCopyOfTheField(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/S.java", "package pkg; public interface S { void go(); }")
        .write("pkg/A.java", "package pkg; class A implements S { public void go() {} }")
        .write("pkg/B.java", "package pkg; class B implements S { public void go() {} }")
        .write(
            "pkg/Ctx.java",
            "package pkg; public class Ctx { private S s; void m() { S local = s; local.go(); } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY)).hasSize(1);
  }

  /** Two sibling blocks declaring the same local name are two variables, not one alias. */
  @Test
  void doesNotTreatASameNamedLocalInAnotherBlockAsAnAlias(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/S.java", "package pkg; public interface S { void go(); }")
        .write("pkg/A.java", "package pkg; class A implements S { public void go() {} }")
        .write("pkg/B.java", "package pkg; class B implements S { public void go() {} }")
        .write(
            "pkg/Ctx.java",
            """
            package pkg;
            public class Ctx {
              private S s;
              private StringBuilder sb;
              void m() {
                { Object x = s; System.out.println(x); }
                { StringBuilder x = sb; x.append(1); }
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY)).isEmpty();
  }

  /** javac numbers local classes per name: Ctx$1Impl and Ctx$2Impl are two subtypes. */
  @Test
  void countsSameNamedLocalClassesSeparately(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/S.java", "package pkg; public interface S { void go(); }")
        .write(
            "pkg/Ctx.java",
            """
            package pkg;
            public class Ctx {
              private S s;
              void a() { class Impl implements S { public void go() {} } s = new Impl(); }
              void b() { class Impl implements S { public void go() {} } s = new Impl(); }
              void run() { s.go(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.STRATEGY))
        .singleElement()
        .satisfies(
            s ->
                assertThat(s.classesFor(PatternRole.CONCRETE_STRATEGY))
                    .containsExactlyInAnyOrder("pkg.Ctx$1Impl", "pkg.Ctx$2Impl"));
  }

  @Test
  void detectsPatternsInFilesUsingJava14To21Syntax(@TempDir Path tempDir) throws IOException {
    // One file per post-Java-13 construct; each carries a singleton so a dropped file is visible.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/WithSwitch.java",
            """
            package pkg;
            public class WithSwitch {
              private static final WithSwitch INSTANCE = new WithSwitch();
              private WithSwitch() {}
              public static WithSwitch getInstance() { return INSTANCE; }
              int f(int x) { return switch (x) { case 1 -> 10; default -> 0; }; }
            }
            """)
        .write(
            "pkg/WithPattern.java",
            """
            package pkg;
            public class WithPattern {
              private static final WithPattern INSTANCE = new WithPattern();
              private WithPattern() {}
              public static WithPattern getInstance() { return INSTANCE; }
              boolean f(Object o) { return o instanceof String s && !s.isEmpty(); }
            }
            """)
        .write(
            "pkg/WithTextBlock.java",
            """
            package pkg;
            public class WithTextBlock {
              private static final WithTextBlock INSTANCE = new WithTextBlock();
              private WithTextBlock() {}
              public static WithTextBlock getInstance() { return INSTANCE; }
              String f() { return \"\"\"
                  hi
                  \"\"\"; }
            }
            """)
        .write(
            "pkg/WithRecordAndSealed.java",
            """
            package pkg;
            public class WithRecordAndSealed {
              private static final WithRecordAndSealed INSTANCE = new WithRecordAndSealed();
              private WithRecordAndSealed() {}
              public static WithRecordAndSealed getInstance() { return INSTANCE; }
              record P(int a) {}
              sealed interface S permits T {}
              record T() implements S {}
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(found)
        .filteredOn(i -> i.type() == PatternType.SINGLETON)
        .flatExtracting(i -> i.classesFor(PatternRole.INSTANCE_HOLDER))
        .containsExactlyInAnyOrder(
            "pkg.WithSwitch", "pkg.WithPattern", "pkg.WithTextBlock", "pkg.WithRecordAndSealed");
  }

  // ---- BRIDGE per the Wikipedia Bridge_pattern page ----

  /** An implementor interface with two concrete implementors, shared by the BRIDGE probes. */
  private static StructuralFixture withRenderingApis(Path root) {
    return StructuralFixture.create(root)
        .write("pkg/RenderingApi.java",
            "package pkg; public interface RenderingApi { void drawCircle(); }")
        .write(
            "pkg/OpenGlApi.java",
                "package pkg; public class OpenGlApi implements RenderingApi { public void "
                    + "drawCircle() {} }")
        .write(
            "pkg/DirectXApi.java",
                "package pkg; public class DirectXApi implements RenderingApi { public void "
                    + "drawCircle() {} }");
  }

  /**
   * The page's Java example delegates one {@code Logger.log} hook. That is the Strategy subset
   * that Bridge's doc comment already describes (a single swappable step is rejected as a Bridge
   * by labellers), so it is not a Bridge. Lambdas still count as implementors when several operations forward to them.
   */
  @Test
  void doesNotFlagTheWikipediaJavaExampleWhoseOnlyHookIsOneLogCall(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "src/main/java/org/wikipedia/examples/BridgeDemo.java",
            """
            package org.wikipedia.examples;

            // Logger has two implementations: info and warning
            @FunctionalInterface
            interface Logger {
                void log(String message);
               \s
                static Logger info() {
                    return message -> System.out.printf("info: %s%n", message);
                }
                static Logger warning() {
                    return message -> System.out.printf("warning: %s%n", message);
                }
            }

            abstract class AbstractAccount {
                private Logger logger = Logger.info();
               \s
                public void setLogger(Logger logger) {
                    this.logger = logger;
                }
               \s
                // the logging part is delegated to the Logger implementation
                protected void operate(String message, boolean result) {
                    logger.log(String.format("%s result %s", message, result));
                }
            }

            class SimpleAccount extends AbstractAccount {
                private int balance;
               \s
                public SimpleAccount(int balance) {
                    this.balance = balance;
                }
               \s
                public boolean isBalanceLow() {
                    return balance < 50;
                }
               \s
                public void withdraw(int amount) {
                    boolean shouldPerform = balance >= amount;
                    if (shouldPerform) {
                        balance -= amount;
                    }
                    operate(String.format("withdraw %s", amount, shouldPerform));
                }
            }

            public class BridgeDemo {
                public static void main(String[] args) {
                    SimpleAccount account = new SimpleAccount(100);
                    account.withdraw(75);
                   \s
                    if (account.isBalanceLow()) {
                        // you can also change the Logger implementation at runtime
                        account.setLogger(Logger.warning());
                    }
                   \s
                    account.withdraw(10);
                    account.withdraw(100);
                }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE)).isEmpty();
  }

  /** Defect 2: an abstract holder with no subclass has no RefinedAbstraction. */
  @Test
  void doesNotFlagBridgeForAnAbstractHolderWithoutASubclass(@TempDir Path tempDir)
      throws IOException {
    withRenderingApis(tempDir)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              private final RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
              public void draw() { api.drawCircle(); }
              public abstract double area();
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE)).isEmpty();
  }

  /**
   * Defect 3: the Implementor is a hierarchy separate from the Abstraction's. A chain of
   * responsibility (Handler → Handler), a parent link (Node.parent) and an implementor whose
   * implementation is itself a refined abstraction (Lit extends Expr implements Operand) share one
   * hierarchy.
   */
  @Test
  void doesNotFlagBridgeWhenTheImplementorSharesTheAbstractionsHierarchy(@TempDir Path tempDir)
      throws IOException {
    Path chain = tempDir.resolve("chain");
    StructuralFixture.create(chain)
        .write(
            "pkg/Handler.java",
            """
            package pkg;
            public abstract class Handler {
              private final Handler next;
              protected Handler(Handler next) { this.next = next; }
              public void handle(String r) { if (next != null) { next.handle(r); } }
            }
            """)
        .write(
            "pkg/AuthHandler.java",
                "package pkg; public class AuthHandler extends Handler { AuthHandler(Handler "
                    + "n) { super(n); } }")
        .write(
            "pkg/LogHandler.java",
                "package pkg; public class LogHandler extends Handler { LogHandler(Handler "
                    + "n) { super(n); } }");
    Path tree = tempDir.resolve("tree");
    StructuralFixture.create(tree)
        .write(
            "pkg/Node.java",
            """
            package pkg;
            public abstract class Node {
              private Node parent;
              public void setParent(Node parent) { this.parent = parent; }
              public int depth() { return parent == null ? 0 : parent.depth() + 1; }
            }
            """)
        .write("pkg/Leaf.java", "package pkg; public class Leaf extends Node {}")
        .write("pkg/Branch.java", "package pkg; public class Branch extends Node {}");
    Path expr = tempDir.resolve("expr");
    StructuralFixture.create(expr)
        .write("pkg/Operand.java", "package pkg; public interface Operand { int value(); }")
        .write(
            "pkg/Expr.java",
            """
            package pkg;
            public abstract class Expr {
              private final Operand operand;
              protected Expr(Operand operand) { this.operand = operand; }
              public int eval() { return operand.value(); }
            }
            """)
        .write(
            "pkg/Lit.java",
            """
            package pkg;
            public class Lit extends Expr implements Operand {
              Lit(Operand o) { super(o); }
              public int value() { return 1; }
            }
            """)
        .write(
            "pkg/Var.java",
                "package pkg; public class Var implements Operand { public int value() { "
                    + "return 2; } }");

    assertThat(ofType(detector.detect(chain), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(tree), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(expr), PatternType.BRIDGE)).isEmpty();
  }

  /**
   * Defect 4: ConcreteImplementors are the implementor's transitive concrete subtypes (≥2), past
   * intermediate abstract layer; abstract classes and interfaces below it are not concrete.
   */
  @Test
  void countsTransitiveConcreteImplementorsOnly(@TempDir Path tempDir) throws IOException {
    Path layered = tempDir.resolve("layered");
    StructuralFixture.create(layered)
        .write("pkg/Device.java", "package pkg; public interface Device { void on(); }")
        .write(
            "pkg/BaseDevice.java",
                "package pkg; public abstract class BaseDevice implements Device { public "
                    + "void on() {} }")
        .write("pkg/SmartDevice.java",
            "package pkg; public interface SmartDevice extends Device {}")
        .write("pkg/Tv.java", "package pkg; public class Tv extends BaseDevice {}")
        .write("pkg/Radio.java", "package pkg; public class Radio extends BaseDevice {}")
        .write(
            "pkg/Remote.java",
            """
            package pkg;
            public abstract class Remote {
              private final Device device;
              protected Remote(Device device) { this.device = device; }
              public void power() { device.on(); }
              public void mute() { device.on(); }
            }
            """)
        .write(
            "pkg/AdvancedRemote.java",
                "package pkg; public class AdvancedRemote extends Remote { "
                    + "AdvancedRemote(Device d) { super(d); } }");
    Path single = tempDir.resolve("single");
    StructuralFixture.create(single)
        .write("pkg/Device.java", "package pkg; public interface Device { void on(); }")
        .write(
            "pkg/BaseDevice.java",
                "package pkg; public abstract class BaseDevice implements Device { public "
                    + "void on() {} }")
        .write("pkg/SmartDevice.java",
            "package pkg; public interface SmartDevice extends Device {}")
        .write("pkg/Tv.java", "package pkg; public class Tv extends BaseDevice {}")
        .write(
            "pkg/Remote.java",
            """
            package pkg;
            public abstract class Remote {
              private final Device device;
              protected Remote(Device device) { this.device = device; }
              public void power() { device.on(); }
            }
            """)
        .write(
            "pkg/AdvancedRemote.java",
                "package pkg; public class AdvancedRemote extends Remote { "
                    + "AdvancedRemote(Device d) { super(d); } }");

    List<PatternInstance> bridges = ofType(detector.detect(layered), PatternType.BRIDGE);

    assertThat(bridges).hasSize(1);
    assertThat(bridges.get(0).classesFor(PatternRole.CONCRETE_IMPLEMENTOR))
        .containsExactlyInAnyOrder("pkg.Tv", "pkg.Radio");
    assertThat(bridges.get(0).classesFor(PatternRole.REFINED_ABSTRACTION))
        .containsExactly("pkg.AdvancedRemote");
    // One concrete implementor (BaseDevice is abstract, SmartDevice an interface): no choice.
    assertThat(ofType(detector.detect(single), PatternType.BRIDGE)).isEmpty();
  }

  /**
   * Defect 5: the implementor is bound at run time. A static field, or one only ever bound to a
   * fixed {@code new X()}, is a compile-time binding.
   */
  @Test
  void doesNotFlagBridgeForAStaticOrHardWiredImplementorField(@TempDir Path tempDir)
      throws IOException {
    Path statics = tempDir.resolve("static");
    withRenderingApis(statics)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              private static RenderingApi api;
              public static void use(RenderingApi a) { api = a; }
              public void draw() { api.drawCircle(); }
            }
            """)
        .write("pkg/Circle.java", "package pkg; public class Circle extends Shape {}");
    Path wired = tempDir.resolve("wired");
    withRenderingApis(wired)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              private final RenderingApi api = new OpenGlApi();
              public void draw() { api.drawCircle(); }
            }
            """)
        .write("pkg/Circle.java", "package pkg; public class Circle extends Shape {}");

    assertThat(ofType(detector.detect(statics), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(wired), PatternType.BRIDGE)).isEmpty();
  }

  /**
   * Defect 6: delegation is a call that really targets the field — not a parameter or local that
   * shadows it, not a {@code java.lang.Object} method; {@code super.f.m()} does count.
   */
  @Test
  void bridgeDelegationMustTargetTheField(@TempDir Path tempDir) throws IOException {
    Path shadowed = tempDir.resolve("shadowed");
    withRenderingApis(shadowed)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
              public void drawWith(RenderingApi api) { api.drawCircle(); }
              public String describe() { return api.toString() + api.hashCode(); }
            }
            """)
        .write(
            "pkg/Circle.java",
                "package pkg; public class Circle extends Shape { Circle(RenderingApi a) { "
                    + "super(a); } }");
    Path viaSuper = tempDir.resolve("super");
    withRenderingApis(viaSuper)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
            }
            """)
        .write(
            "pkg/Circle.java",
            """
            package pkg;
            public class Circle extends Shape {
              Circle(RenderingApi a) { super(a); }
              public void draw() { super.api.drawCircle(); }
              public void fill() { super.api.drawCircle(); }
            }
            """);

    assertThat(ofType(detector.detect(shadowed), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(viaSuper), PatternType.BRIDGE))
        .singleElement()
        .satisfies(
            b -> assertThat(b.classesFor(PatternRole.ABSTRACTION)).containsExactly("pkg.Shape"));
  }

  /**
   * Defect 7, decided: the page's C# example (holder implements an abstraction interface, no
   * subclass) is not reported as BRIDGE. Its only abstraction class has no RefinedAbstraction, and
   * the shape is any Strategy Context that implements an interface; it stays a STRATEGY.
   */
  @Test
  void doesNotFlagTheWikipediaCSharpShapeAsBridge(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "src/main/java/wikipedia/examples/IBridge.java",
            "package wikipedia.examples; interface IBridge { void function1(); void function2(); }")
        .write(
            "src/main/java/wikipedia/examples/Bridge1.java",
            """
            package wikipedia.examples;
            class Bridge1 implements IBridge {
              public void function1() { System.out.println("Bridge1.Function1"); }
              public void function2() { System.out.println("Bridge1.Function2"); }
            }
            """)
        .write(
            "src/main/java/wikipedia/examples/Bridge2.java",
            """
            package wikipedia.examples;
            class Bridge2 implements IBridge {
              public void function1() { System.out.println("Bridge2.Function1"); }
              public void function2() { System.out.println("Bridge2.Function2"); }
            }
            """)
        .write(
            "src/main/java/wikipedia/examples/IAbstractBridge.java",
                "package wikipedia.examples; interface IAbstractBridge { void callMethod1(); "
                    + "void callMethod2(); }")
        .write(
            "src/main/java/wikipedia/examples/AbstractBridge.java",
            """
            package wikipedia.examples;
            class AbstractBridge implements IAbstractBridge {
              public IBridge bridge;
              public AbstractBridge(IBridge bridge) { this.bridge = bridge; }
              public void callMethod1() { this.bridge.function1(); }
              public void callMethod2() { this.bridge.function2(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(ofType(found, PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(found, PatternType.STRATEGY))
        .singleElement()
        .satisfies(
            s ->
                assertThat(s.classesFor(PatternRole.CONTEXT))
                    .containsExactly("wikipedia.examples.AbstractBridge"));
  }

  // ---- Review follow-up: scoped shadowing, constants, initializers, lambdas ----

  private static StructuralFixture withImplLambdas(Path root, String abstraction) {
    return StructuralFixture.create(root)
        .write("pkg/Impl.java", "package pkg; public interface Impl { void op(); }")
        .write("pkg/Abs.java", abstraction)
        .write("pkg/Refined.java", "package pkg; public class Refined extends Abs {}");
  }

  @Test
  void bridgeRunTimeBindingIgnoresConstantsAndSeesInstanceInitializers(@TempDir Path tempDir)
      throws IOException {
    Path constant = tempDir.resolve("constant");
    withImplLambdas(
            constant,
            """
            package pkg;
            public abstract class Abs {
              private Impl impl = Impls.NOOP;
              void run() { impl.op(); }
            }
            """)
        .write(
            "pkg/Impls.java",
            """
            package pkg;
            public class Impls {
              static final Impl NOOP = () -> {};
              static final Impl OTHER = () -> {};
            }
            """);
    Path initializer = tempDir.resolve("initializer");
    withImplLambdas(
            initializer,
            """
            package pkg;
            public abstract class Abs {
              private Impl impl;
              { impl = Factory.make(); }
              void run() { impl.op(); }
              void stop() { impl.op(); }
            }
            """)
        .write(
            "pkg/Factory.java",
            """
            package pkg;
            public class Factory {
              static Impl make() { return () -> {}; }
              static Impl other() { return () -> {}; }
            }
            """);

    assertThat(ofType(detector.detect(constant), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(initializer), PatternType.BRIDGE)).hasSize(1);
  }

  @Test
  void bridgeShadowingIsScopedToTheDeclaration(@TempDir Path tempDir) throws IOException {
    withImplLambdas(
        tempDir,
        """
        package pkg;
        public abstract class Abs {
          private Impl impl;
          Abs(Impl i) { impl = i; }
          void run() {
            impl.op();
            try { run(); } catch (RuntimeException impl) { impl.printStackTrace(); }
          }
          void stop() { impl.op(); }
          void wire() { Impl a = () -> {}; Impl b = () -> {}; }
        }
        """);

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE)).hasSize(1);
  }

  @Test
  void bridgeLambdasAreTypedThroughOverloadsEnumsAndOuterClasses(@TempDir Path tempDir)
      throws IOException {
    withImplLambdas(
            tempDir,
            """
            package pkg;
            public abstract class Abs extends Base {
              private Impl impl;
              void use(Impl i) { this.impl = i; }
              void run() { impl.op(); }
              void stop() { impl.op(); }
              void wire() { use(() -> {}); }
              class Inner { void wire() { use(() -> {}); } }
              enum Mode {
                A(() -> {});
                Mode(Impl i) {}
              }
            }
            """)
        .write("pkg/Base.java", "package pkg; class Base { void use(int a, Impl i) {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE))
        .singleElement()
        .satisfies(
            b ->
                assertThat(b.classesFor(PatternRole.CONCRETE_IMPLEMENTOR))
                    .containsExactlyInAnyOrder(
                        "pkg.Abs$lambda$1", "pkg.Abs.Inner$lambda$1", "pkg.Abs.Mode$lambda$1"));
  }

  // ---- ADAPTER per the Wikipedia Adapter_pattern page ----

  private static StructuralFixture withTargetAndLegacy(Path root) {
    return StructuralFixture.create(root)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void old() {} }");
  }

  /** Kept green: the page's Java example, verbatim. */
  @Test
  void flagsTheWikipediaJavaAdapterExample(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "src/main/java/org/wikipedia/examples/AdapterDemo.java",
            """
            package org.wikipedia.examples;

            interface ILightningPhone {
                void recharge();
                void useLightning();
            }

            interface IMicroUsbPhone {
                void recharge();
                void useMicroUsb();
            }

            class Iphone implements ILightningPhone {
                private boolean connector;

                @Override
                public void useLightning() {
                    connector = true;
                    System.out.println("Lightning connected");
                }

                @Override
                public void recharge() {
                    if (connector) {
                        System.out.println("Recharge started");
                        System.out.println("Recharge finished");
                    } else {
                        System.out.println("Connect Lightning first");
                    }
                }
            }

            class Android implements IMicroUsbPhone {
                private boolean connector;

                @Override
                public void useMicroUsb() {
                    connector = true;
                    System.out.println("MicroUsb connected");
                }

                @Override
                public void recharge() {
                    if (connector) {
                        System.out.println("Recharge started");
                        System.out.println("Recharge finished");
                    } else {
                        System.out.println("Connect MicroUsb first");
                    }
                }
            }
            /* exposing the target interface while wrapping source object */
            class LightningToMicroUsbAdapter implements IMicroUsbPhone {
                private final ILightningPhone lightningPhone;

                public LightningToMicroUsbAdapter(ILightningPhone lightningPhone) {
                    this.lightningPhone = lightningPhone;
                }

                @Override
                public void useMicroUsb() {
                    System.out.println("MicroUsb connected");
                    lightningPhone.useLightning();
                }

                @Override
                public void recharge() {
                    lightningPhone.recharge();
                }
            }

            public class AdapterDemo {
                static void rechargeMicroUsbPhone(IMicroUsbPhone phone) {
                    phone.useMicroUsb();
                    phone.recharge();
                }

                static void rechargeLightningPhone(ILightningPhone phone) {
                    phone.useLightning();
                    phone.recharge();
                }

                public static void main(String[] args) {
                    Android android = new Android();
                    Iphone iPhone = new Iphone();

                    System.out.println("Recharging android with MicroUsb");
                    rechargeMicroUsbPhone(android);

                    System.out.println("Recharging iPhone with Lightning");
                    rechargeLightningPhone(iPhone);

                    System.out.println("Recharging iPhone with MicroUsb");
                    rechargeMicroUsbPhone(new LightningToMicroUsbAdapter(iPhone));
                }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER))
                  .containsExactly("org.wikipedia.examples.LightningToMicroUsbAdapter");
              assertThat(a.classesFor(PatternRole.TARGET))
                  .containsExactly("org.wikipedia.examples.IMicroUsbPhone");
              assertThat(a.classesFor(PatternRole.ADAPTEE))
                  .containsExactly("org.wikipedia.examples.ILightningPhone");
            });
  }

  /** Defect 1: the adaptee call must sit in a method that implements a Target method. */
  @Test
  void adapterCallMustBeInsideATargetMethod(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/OrderService.java",
            """
            package pkg;
            public class OrderService implements Target {
              private final Legacy repo;
              public OrderService(Legacy repo) { this.repo = repo; }
              public void request() { /* no adaptee call */ }
              public void audit() { repo.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /**
   * Defect 2: marker/boilerplate supertypes, private helpers no Target method reaches
   * (it follows the ones it does reach) and static fields are no Adapter.
   */
  @Test
  void adapterIgnoresBoilerplateSupertypesHelpersAndStaticFields(@TempDir Path tempDir)
      throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/Job.java",
            """
            package pkg;
            public class Job implements Runnable, java.io.Serializable {
              private final Legacy legacy;
              public Job(Legacy legacy) { this.legacy = legacy; }
              @Override public void run() { legacy.old(); }
            }
            """)
        .write(
            "pkg/AppException.java",
            """
            package pkg;
            public class AppException extends RuntimeException {
              private final Legacy legacy;
              public AppException(Legacy legacy) { this.legacy = legacy; }
              @Override public String getMessage() { legacy.old(); return "x"; }
            }
            """)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper implements Target {
              private final Legacy legacy;
              public Helper(Legacy legacy) { this.legacy = legacy; }
              public void request() {}
              public void other() { help(); }
              private void help() { legacy.old(); }
            }
            """)
        .write(
            "pkg/Statics.java",
            """
            package pkg;
            public class Statics implements Target {
              private static Legacy legacy;
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** Defect 3: a Strategy context, or a Decorator with an extra collaborator, is not an Adapter. */
  @Test
  void adapterExcludesStrategyContextsAndDecorators(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write("pkg/Algo.java", "package pkg; public interface Algo { void run(); }")
        .write(
            "pkg/FastAlgo.java",
            "package pkg; public class FastAlgo implements Algo { public void run() {} }")
        .write(
            "pkg/SlowAlgo.java",
            "package pkg; public class SlowAlgo implements Algo { public void run() {} }")
        .write(
            "pkg/Ctx.java",
            """
            package pkg;
            public class Ctx implements Target {
              private final Algo algo;
              public Ctx(Algo algo) { this.algo = algo; }
              public void request() { algo.run(); }
            }
            """)
        .write("pkg/Audit.java", "package pkg; public class Audit { public void log() {} }")
        .write(
            "pkg/Comp.java",
            "package pkg; public interface Comp { void render(); }")
        .write(
            "pkg/Deco.java",
            """
            package pkg;
            public class Deco implements Comp {
              private final Comp inner;
              private final Audit audit;
              public Deco(Comp inner, Audit audit) { this.inner = inner; this.audit = audit; }
              public void render() { inner.render(); audit.log(); }
            }
            """);

    List<PatternInstance> found = detector.detect(tempDir);

    assertThat(ofType(found, PatternType.STRATEGY)).isNotEmpty();
    assertThat(ofType(found, PatternType.DECORATOR)).isNotEmpty();
    assertThat(ofType(found, PatternType.ADAPTER)).isEmpty();
  }

  /** Defect 4: a same-interface proxy is not an Adapter: the adaptee already is a Target. */
  @Test
  void adapterExcludesAdapteesThatShareTheTarget(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Shape.java", "package pkg; public interface Shape { void draw(); }")
        .write(
            "pkg/Circle.java",
            "package pkg; public class Circle implements Shape { public void draw() {} }")
        .write(
            "pkg/CachedCircle.java",
            """
            package pkg;
            public class CachedCircle implements Shape {
              private final Circle circle;
              public CachedCircle(Circle circle) { this.circle = circle; }
              public void draw() { circle.draw(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** A same-name, same-arity pass-through is delegation, not interface translation. */
  @Test
  void doesNotFlagAdapterForASameNamePassThrough(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(String s); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void request(String s) {} }")
        .write(
            "pkg/Pass.java",
            """
            package pkg;
            public class Pass implements Target {
              private final Legacy legacy;
              public Pass(Legacy legacy) { this.legacy = legacy; }
              public void request(String s) { legacy.request(s); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** A same-name call whose result is reshaped by another call is translation (Wikipedia run-time adapter). */
  @Test
  void flagsAdapterWhoseAdapteeResultIsReshapedBeforeReturning(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { String data(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public String data() { return \"\"; } }")
        .write(
            "pkg/Wrap.java",
            """
            package pkg;
            public class Wrap implements Target {
              private final Legacy legacy;
              public Wrap(Legacy legacy) { this.legacy = legacy; }
              public String data() { return format(legacy.data()); }
              private String format(String s) { return s.trim(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).hasSize(1);
  }

  /** Siblings that extend one base to implement the same Target are a template family. */
  @Test
  void doesNotFlagClassAdapterWhenSiblingsImplementTheTarget(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void keys(); }")
        .write(
            "pkg/Reader.java",
            """
            package pkg;
            public abstract class Reader {
              public String lines() { return ""; }
            }
            """)
        .write(
            "pkg/Arc.java",
            """
            package pkg;
            public class Arc extends Reader implements Target {
              public void keys() { lines(); }
            }
            """)
        .write(
            "pkg/Lirs.java",
            """
            package pkg;
            public class Lirs extends Reader implements Target {
              public void keys() { lines(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** A queried abstract type (metadata) is not an implementor, even with two subtypes. */
  @Test
  void doesNotFlagBridgeWhenTheFieldIsOnlyQueried(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Type.java", "package pkg; public abstract class Type { public boolean isMap() { return false; } public String raw() { return \"\"; } }")
        .write("pkg/MapType.java", "package pkg; public class MapType extends Type { public boolean isMap() { return true; } }")
        .write("pkg/SimpleType.java", "package pkg; public class SimpleType extends Type {}")
        .write(
            "pkg/Ser.java",
            """
            package pkg;
            public abstract class Ser {
              private final Type type;
              protected Ser(Type type) { this.type = type; }
              public void write() { if (type.isMap()) { type.raw(); } }
            }
            """)
        .write("pkg/MapSer.java", "package pkg; public class MapSer extends Ser { public MapSer(Type t) { super(t); } }")
        .write("pkg/BeanSer.java", "package pkg; public class BeanSer extends Ser { public BeanSer(Type t) { super(t); } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE)).isEmpty();
  }

  /** Defect 5: a parameter, local or catch variable named like the field is not the field. */
  @Test
  void adapterDelegationMustTargetTheField(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/Shadowing.java",
            """
            package pkg;
            public class Shadowing implements Target {
              private final Legacy legacy;
              public Shadowing(Legacy legacy) { this.legacy = legacy; }
              public void request() { Legacy legacy = new Legacy(); legacy.old(); }
            }
            """)
        .write(
            "pkg/Lambdas.java",
            """
            package pkg;
            public class Lambdas implements Target {
              private final Legacy legacy = null;
              public void request() {
                java.util.function.Consumer<Legacy> c = legacy -> legacy.old();
                try { c.accept(null); } catch (RuntimeException legacy) { legacy.getCause(); }
              }
            }
            """)
        .write(
            "pkg/ObjectMethods.java",
            """
            package pkg;
            public class ObjectMethods implements Target {
              private final Legacy legacy = null;
              public void request() { System.out.println(legacy.toString() + legacy.hashCode()); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** Defect 6: class adapter: {@code extends Adaptee implements Target}, calls inherited method. */
  @Test
  void flagsAClassAdapter(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write(
            "pkg/Adaptee.java",
            "package pkg; public class Adaptee { public void specificRequest() {} }")
        .write(
            "pkg/ClassAdapter.java",
            """
            package pkg;
            public class ClassAdapter extends Adaptee implements Target {
              public void request() { specificRequest(); }
            }
            """)
        .write(
            "pkg/Base.java",
            "package pkg; public class Base implements Target { public void request() {} }")
        .write(
            "pkg/Loud.java",
            """
            package pkg;
            public class Loud extends Base {
              public void request() { super.request(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.ClassAdapter");
              assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("pkg.Target");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Adaptee");
            });
  }

  /** Defect 7: an adaptee from the JDK or a library, marked as external; JDK utilities are not. */
  @Test
  void flagsAnExternalAdapteeButNotJdkUtilityTypes(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Sink.java", "package pkg; public interface Sink { void write(String s); }")
        .write(
            "pkg/LogSink.java",
            """
            package pkg;
            import java.util.logging.Logger;
            public class LogSink implements Sink {
              private final Logger logger;
              public LogSink(Logger logger) { this.logger = logger; }
              public void write(String s) { logger.info(s); }
            }
            """)
        .write(
            "pkg/CacheSink.java",
            """
            package pkg;
            import java.util.Map;
            public class CacheSink implements Sink {
              private final Map<String, String> cache;
              public CacheSink(Map<String, String> cache) { this.cache = cache; }
              public void write(String s) { cache.put(s, s); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.LogSink");
              assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("pkg.Sink");
              assertThat(a.classesFor(PatternRole.EXTERNAL_ADAPTEE))
                  .containsExactly("java.util.logging.Logger");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).isEmpty();
            });
  }

  /** Defect 8: the adaptee field is declared in a base adapter. */
  @Test
  void flagsAnAdapteeFieldInheritedFromABaseAdapter(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/BaseAdapter.java",
            """
            package pkg;
            public abstract class BaseAdapter implements Target {
              protected Legacy legacy;
              protected BaseAdapter(Legacy legacy) { this.legacy = legacy; }
            }
            """)
        .write(
            "pkg/Concrete.java",
            """
            package pkg;
            public class Concrete extends BaseAdapter {
              public Concrete(Legacy l) { super(l); }
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.Concrete");
              assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("pkg.Target");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy");
            });
  }

  /** Defect 9: a record component is a field. */
  @Test
  void flagsARecordAdapter(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/RecAdapter.java",
            """
            package pkg;
            public record RecAdapter(Legacy legacy) implements Target {
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.RecAdapter");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy");
            });
  }

  /** Defect 10: an anonymous class adapting a captured parameter, local or field. */
  @Test
  void flagsAnAnonymousAdapter(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/Wrappers.java",
            """
            package pkg;
            public class Wrappers {
              private Legacy shared = new Legacy();
              Target wrap(Legacy legacy) {
                return new Target() { public void request() { legacy.old(); } };
              }
              Target wrapShared() {
                return new Target() { public void request() { shared.old(); } };
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .extracting(a -> a.classesFor(PatternRole.ADAPTER).iterator().next())
        .containsExactlyInAnyOrder("pkg.Wrappers$1", "pkg.Wrappers$2");
  }

  /** Defect 11: the adaptee is a type parameter bounded by a project type. */
  @Test
  void flagsABoundedTypeParameterAdaptee(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/BoundAdapter.java",
            """
            package pkg;
            public class BoundAdapter<T extends Legacy> implements Target {
              private final T legacy;
              public BoundAdapter(T legacy) { this.legacy = legacy; }
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy"));
  }

  /** A library supertype is no Target; a qualified library adaptee resolves through its import. */
  @Test
  void adapterTargetsAreProjectTypesAndQualifiedAdapteesResolveThroughImports(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Sink.java", "package pkg; public interface Sink { void write(String s); }")
        .write(
            "pkg/Meter.java",
            "package pkg; import java.sql.Connection; public class Meter { Connection.Foo foo; }")
        .write(
            "pkg/Wrapper.java",
            """
            package pkg;
            import java.sql.Statement;
            public class Wrapper extends java.io.InputStream {
              private final Legacy legacy = null;
              @Override public int read() { legacy.old(); return 0; }
            }
            """)
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void old() {} }")
        .write(
            "pkg/StmtSink.java",
            """
            package pkg;
            import java.sql.Statement;
            public class StmtSink implements Sink {
              private final Statement.Inner inner = null;
              public void write(String s) { inner.run(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.StmtSink");
              assertThat(a.classesFor(PatternRole.EXTERNAL_ADAPTEE))
                  .containsExactly("java.sql.Statement.Inner");
            });
  }

  // ---- Review follow-up on the ADAPTER fix ----

  @Test
  void adapterIgnoresNestedAndSubpackageJdkTypes(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/Entries.java",
            """
            package pkg;
            import java.util.Map;
            import java.util.regex.Pattern;
            import java.lang.reflect.Method;
            public class Entries implements Target {
              private Map.Entry<String, String> entry;
              private Pattern pattern;
              private Method method;
              public void request() { entry.getValue(); pattern.pattern(); method.getName(); }
            }
            """)
        .write(
            "pkg/Wildcards.java",
            """
            package pkg;
            import java.util.*;
            public class Wildcards implements Target {
              private Map.Entry<String, String> entry;
              private Thread.UncaughtExceptionHandler handler;
              public void request() { entry.getValue(); handler.hashCode(); handler.toString(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  @Test
  void anonymousAdapterResolvesEachNameAtItsOwnDeclaration(@TempDir Path tempDir)
      throws IOException {
    withTargetAndLegacy(tempDir)
        .write("pkg/Other.java", "package pkg; public class Other { public void old() {} }")
        .write(
            "pkg/Outer.java",
            """
            package pkg;
            public class Outer {
              Other legacy;
              Target own() {
                return new Target() {
                  Legacy legacy = new Legacy();
                  public void request() { legacy.old(); }
                };
              }
              Target perUse(Legacy legacy) {
                return new Target() {
                  void put(Legacy legacy) { legacy.old(); }
                  public void request() { legacy.old(); }
                };
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .satisfiesExactlyInAnyOrder(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.Outer$1");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy");
            },
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("pkg.Outer$2");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy");
            });
  }

  @Test
  void innerAndLocalClassesAdaptCapturedState(@TempDir Path tempDir) throws IOException {
    withTargetAndLegacy(tempDir)
        .write(
            "pkg/Outer.java",
            """
            package pkg;
            public class Outer {
              Legacy legacy;
              class Inner implements Target {
                public void request() { legacy.old(); }
              }
              Target local(Legacy l) {
                class Loc implements Target {
                  public void request() { l.old(); }
                }
                return new Loc();
              }
              <L extends Legacy> Target generic(L l) {
                return new Target() { public void request() { l.old(); } };
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .extracting(a -> a.classesFor(PatternRole.ADAPTER).iterator().next())
        .containsExactlyInAnyOrder("pkg.Outer.Inner", "pkg.Outer$1Loc", "pkg.Outer$1");
    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .allSatisfy(
            a -> assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy"));
  }

  @Test
  void adapterDoesNotInheritPackagePrivateFieldsFromAnotherPackage(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("a/Target.java", "package a; public interface Target { void request(); }")
        .write("a/Legacy.java", "package a; public class Legacy { public void old() {} }")
        .write(
            "a/BaseAdapter.java",
            """
            package a;
            public abstract class BaseAdapter implements Target {
              Legacy legacy;
            }
            """)
        .write(
            "b/Concrete.java",
            """
            package b;
            public class Concrete extends a.BaseAdapter {
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  // Remaining ADAPTER/BRIDGE false negatives and false positives.

  /**
   * Fix 1: delegation through same-class helpers, as in the JDK's {@code
   * sun.nio.cs.StreamDecoder}: {@code read} → private {@code lockedRead} → package-private {@code
   * implRead} → private {@code readBytes} → {@code in.read(..)}. Followed up to three helper calls
   * deep; public or protected overridable methods are not followed, nor is a fourth hop.
   */
  @Test
  void adapterFollowsSameClassHelpersFromATargetMethod(@TempDir Path tempDir) throws IOException {
    Path decoder = tempDir.resolve("decoder");
    StructuralFixture.create(decoder)
        .write(
            "io/Reader.java",
            "package io; public abstract class Reader { public abstract int read(char[] c, int off,"
                + " int len); }")
        .write("io/InputStream.java", "package io; public class InputStream { public int read("
            + "byte[] b, int off, int len) { return -1; } }")
        .write(
            "io/StreamDecoder.java",
            """
            package io;
            public class StreamDecoder extends Reader {
              private final InputStream in;
              public StreamDecoder(InputStream in) { this.in = in; }
              public int read(char[] cbuf, int offset, int length) {
                return lockedRead(cbuf, offset, length);
              }
              private int lockedRead(char[] cbuf, int off, int len) { return implRead(cbuf, off, len); }
              int implRead(char[] cbuf, int off, int end) { return this.readBytes(); }
              private int readBytes() { return in.read(new byte[8], 0, 8); }
            }
            """);
    Path tooDeep = tempDir.resolve("deep");
    withTargetAndLegacy(tooDeep)
        .write(
            "pkg/Deep.java",
            """
            package pkg;
            public class Deep implements Target {
              private final Legacy legacy;
              public Deep(Legacy legacy) { this.legacy = legacy; }
              public void request() { a(); }
              private void a() { b(); }
              private void b() { c(); }
              private void c() { d(); }
              private void d() { legacy.old(); }
            }
            """)
        .write(
            "pkg/Hook.java",
            """
            package pkg;
            public class Hook implements Target {
              private final Legacy legacy;
              public Hook(Legacy legacy) { this.legacy = legacy; }
              public void request() { hook(); }
              protected void hook() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(decoder), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTER)).containsExactly("io.StreamDecoder");
              assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("io.Reader");
              assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("io.InputStream");
            });
    assertThat(ofType(detector.detect(tooDeep), PatternType.ADAPTER)).isEmpty();
  }

  /** Fix 1 for class adapters: the inherited Adaptee method is called from a helper. */
  @Test
  void classAdapterFollowsSameClassHelpers(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write(
            "pkg/Adaptee.java",
            "package pkg; public class Adaptee { public void specificRequest() {} }")
        .write(
            "pkg/ClassAdapter.java",
            """
            package pkg;
            public class ClassAdapter extends Adaptee implements Target {
              public void request() { forward(); }
              private void forward() { specificRequest(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Adaptee"));
  }

  /**
   * Fix 2: a same-arity overload of a Target method is not a Target method when the
   * parameter types resolve and differ. Type parameters ({@code Sink<T>.put(T)}) still match.
   */
  @Test
  void adapterTargetMethodMatchesParameterTypes(@TempDir Path tempDir) throws IOException {
    Path overload = tempDir.resolve("overload");
    StructuralFixture.create(overload)
        .write("pkg/Target.java", "package pkg; public interface Target { void request(String s); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void old() {} }")
        .write(
            "pkg/Overload.java",
            """
            package pkg;
            public class Overload implements Target {
              private final Legacy legacy;
              public Overload(Legacy legacy) { this.legacy = legacy; }
              public void request(String s) {}
              public void request(int n) { legacy.old(); }
              public void request(Legacy[] all) { legacy.old(); }
            }
            """);
    Path generic = tempDir.resolve("generic");
    StructuralFixture.create(generic)
        .write(
            "pkg/Sink.java",
            "package pkg; public interface Sink<T> { void put(T t); void putAll(String... s); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void old() {} }")
        .write(
            "pkg/LegacySink.java",
            """
            package pkg;
            public class LegacySink implements Sink<java.util.List<String>> {
              private final Legacy legacy;
              public LegacySink(Legacy legacy) { this.legacy = legacy; }
              public void put(java.util.List<String> t) { legacy.old(); }
              public void putAll(String[] s) {}
            }
            """)
        .write(
            "pkg/ArraySink.java",
            """
            package pkg;
            public class ArraySink implements Sink<String> {
              private final Legacy legacy;
              public ArraySink(Legacy legacy) { this.legacy = legacy; }
              public void put(String t) {}
              public void putAll(String[] s) { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(overload), PatternType.ADAPTER)).isEmpty();
    assertThat(ofType(detector.detect(generic), PatternType.ADAPTER))
        .extracting(a -> a.classesFor(PatternRole.ADAPTER).iterator().next())
        .containsExactlyInAnyOrder("pkg.LegacySink", "pkg.ArraySink");
  }

  /** Fix 3: a local that is reassigned anywhere in the method is not an alias. */
  @Test
  void reassignedLocalIsNotAnAliasOfTheField(@TempDir Path tempDir) throws IOException {
    Path reassigned = tempDir.resolve("reassigned");
    withTargetAndLegacy(reassigned)
        .write(
            "pkg/Reassigned.java",
            """
            package pkg;
            public class Reassigned implements Target {
              private final Legacy legacy;
              public Reassigned(Legacy legacy) { this.legacy = legacy; }
              public void request() {
                Legacy local = legacy;
                local = new Legacy();
                local.old();
              }
            }
            """);
    Path kept = tempDir.resolve("kept");
    withTargetAndLegacy(kept)
        .write(
            "pkg/Alias.java",
            """
            package pkg;
            public class Alias implements Target {
              private final Legacy legacy;
              public Alias(Legacy legacy) { this.legacy = legacy; }
              public void request() { Legacy local = legacy; local.old(); }
            }
            """);

    assertThat(ofType(detector.detect(reassigned), PatternType.ADAPTER)).isEmpty();
    assertThat(ofType(detector.detect(kept), PatternType.ADAPTER)).hasSize(1);
  }

  /**
   * Fix 4: inside an anonymous or local class, {@code this.f} is the inner class's
   * field, and a bare {@code f} the inner class declares is its own; only a bare {@code f}
   * captured from outside is the abstraction's field.
   */
  @Test
  void bridgeDelegationInsideAnInnerClassMustBeCaptured(@TempDir Path tempDir)
      throws IOException {
    Path inner = tempDir.resolve("inner");
    withRenderingApis(inner)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
              public Runnable anonymous() {
                return new Runnable() {
                  RenderingApi api = new OpenGlApi();
                  public void run() { this.api.drawCircle(); }
                };
              }
              public Runnable local() {
                class Painter implements Runnable {
                  RenderingApi api = new DirectXApi();
                  public void run() { api.drawCircle(); }
                }
                return new Painter();
              }
            }
            """)
        .write(
            "pkg/Circle.java",
            "package pkg; public class Circle extends Shape { Circle(RenderingApi a) { super(a); } }");
    Path captured = tempDir.resolve("captured");
    withRenderingApis(captured)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
              public void draw() { api.drawCircle(); }
              public Runnable later() {
                return new Runnable() { public void run() { api.drawCircle(); } };
              }
            }
            """)
        .write(
            "pkg/Circle.java",
            "package pkg; public class Circle extends Shape { Circle(RenderingApi a) { super(a); } }");

    assertThat(ofType(detector.detect(inner), PatternType.BRIDGE)).isEmpty();
    assertThat(ofType(detector.detect(captured), PatternType.BRIDGE))
        .singleElement()
        .satisfies(
            b -> assertThat(b.classesFor(PatternRole.ABSTRACTION)).containsExactly("pkg.Shape"));
  }

  /**
   * Review follow-up: a helper name is followed only when no same-arity overload could be
   * an overridable or Target method; varargs helpers are followed; a Target method is never
   * another Target method's helper; an enum with constant bodies can override its helpers.
   */
  @Test
  void adapterHelperFollowingRespectsOverloadsVarargsTargetsAndEnums(@TempDir Path tempDir)
      throws IOException {
    Path overload = tempDir.resolve("overload");
    withTargetAndLegacy(overload)
        .write(
            "pkg/H.java",
            """
            package pkg;
            public class H implements Target {
              private final Legacy legacy;
              public H(Legacy legacy) { this.legacy = legacy; }
              public void request() { help(1); }
              public void help(int x) {}
              private void help(String s) { legacy.old(); }
            }
            """)
        .write(
            "pkg/Op.java",
            """
            package pkg;
            public enum Op implements Target {
              PLUS { public void help() {} };
              private Legacy legacy;
              public void request() { help(); }
              public void help() { legacy.old(); }
            }
            """);
    Path followed = tempDir.resolve("followed");
    withTargetAndLegacy(followed)
        .write(
            "pkg/Varargs.java",
            """
            package pkg;
            public class Varargs implements Target {
              private final Legacy legacy;
              public Varargs(Legacy legacy) { this.legacy = legacy; }
              public void request() { log("a", "b"); }
              private void log(String... xs) { legacy.old(); }
            }
            """);
    Path twoTargets = tempDir.resolve("targets");
    StructuralFixture.create(twoTargets)
        .write("pkg/A.java", "package pkg; public interface A { void a(); }")
        .write("pkg/B.java", "package pkg; public interface B { void b(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { public void old() {} }")
        .write(
            "pkg/Both.java",
            """
            package pkg;
            public final class Both implements A, B {
              private final Legacy legacy;
              public Both(Legacy legacy) { this.legacy = legacy; }
              public void a() { b(); }
              public void b() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(overload), PatternType.ADAPTER)).isEmpty();
    assertThat(ofType(detector.detect(followed), PatternType.ADAPTER))
        .extracting(a -> a.classesFor(PatternRole.ADAPTER).iterator().next())
        .containsExactly("pkg.Varargs");
    assertThat(ofType(detector.detect(twoTargets), PatternType.ADAPTER))
        .singleElement()
        .satisfies(a -> assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("pkg.B"));
  }

  /** Review follow-up: {@code Outer.this.f} inside an anonymous class is the outer field. */
  @Test
  void bridgeCountsAQualifiedThisInsideAnInnerClass(@TempDir Path tempDir) throws IOException {
    withRenderingApis(tempDir)
        .write(
            "pkg/Shape.java",
            """
            package pkg;
            public abstract class Shape {
              protected RenderingApi api;
              protected Shape(RenderingApi api) { this.api = api; }
              public void draw() { api.drawCircle(); }
              public Runnable later() {
                return new Runnable() { public void run() { Shape.this.api.drawCircle(); } };
              }
            }
            """)
        .write(
            "pkg/Circle.java",
            "package pkg; public class Circle extends Shape { Circle(RenderingApi a) { super(a); } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.BRIDGE)).hasSize(1);
  }

  /**
   * Regression found on slf4j's {@code JDK14LoggerAdapter}: a class adapter's Target must
   * not share the superclass's interface. {@code LocationAwareLogger extends Logger} and the
   * superclass {@code LegacyAbstractLogger} implements {@code Logger}, so the superclass is not an
   * Adaptee, even when a Target method reaches its inherited methods through a helper.
   */
  @Test
  void classAdapterTargetMustNotShareTheSuperclassInterface(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("log/Logger.java", "package log; public interface Logger { void info(String s); }")
        .write(
            "log/LocationAwareLogger.java",
            "package log; public interface LocationAwareLogger extends Logger { void log(String s);"
                + " }")
        .write(
            "log/AbstractLogger.java",
            """
            package log;
            public abstract class AbstractLogger implements Logger {
              public void info(String s) { handle(s); }
              protected abstract void handle(String s);
              protected String format(String s) { return s; }
            }
            """)
        .write(
            "log/LegacyAbstractLogger.java",
            "package log; public abstract class LegacyAbstractLogger extends AbstractLogger {}")
        .write(
            "log/JdkAdapter.java",
            """
            package log;
            public class JdkAdapter extends LegacyAbstractLogger implements LocationAwareLogger {
              public void log(String s) { emit(s); }
              protected void handle(String s) {}
              private void emit(String s) { format(s); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER)).isEmpty();
  }

  /** Review follow-up on the slf4j fix: a shared method-less marker does not unflag a class adapter. */
  @Test
  void classAdapterMayShareAMarkerInterfaceWithItsAdaptee(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Marker.java", "package pkg; public interface Marker {}")
        .write(
            "pkg/Target.java",
            "package pkg; public interface Target extends Marker { void request(); }")
        .write(
            "pkg/Adaptee.java",
            "package pkg; public class Adaptee implements Marker { public void specificRequest() {}"
                + " }")
        .write(
            "pkg/ClassAdapter.java",
            """
            package pkg;
            public class ClassAdapter extends Adaptee implements Target {
              public void request() { specificRequest(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Adaptee"));
  }

  /** Single-type imports shadow the same package: {@code import external.Service} wins. */
  @Test
  void singleTypeImportShadowsASamePackageTypeWithTheSameSimpleName(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("p/Target.java", "package p; public interface Target { void request(); }")
        .write("p/Service.java", "package p; public class Service { public void serve() {} }")
        .write(
            "p/A.java",
            """
            package p;
            import external.Service;
            public class A implements Target {
              private Service service;
              public void request() { service.serve(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> {
              assertThat(a.classesFor(PatternRole.ADAPTEE)).isEmpty();
              assertThat(a.classesFor(PatternRole.EXTERNAL_ADAPTEE))
                  .containsExactly("external.Service");
            });
  }

  /** A project class named {@code Exception} is not the JDK exception the holder extends. */
  @Test
  void projectClassNamedExceptionIsNotTheJdkThrowable(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Exception.java", "package pkg; public class Exception {}")
        .write("pkg/Target.java", "package pkg; public interface Target { void request(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { void old() {} }")
        .write(
            "pkg/Adapter.java",
            """
            package pkg;
            public class Adapter extends Exception implements Target {
              private Legacy legacy;
              public void request() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> assertThat(a.classesFor(PatternRole.ADAPTEE)).containsExactly("pkg.Legacy"));
  }

  /** A project class named {@code Map} is not {@code java.util.Map}, so no Flyweight cache. */
  @Test
  void projectClassNamedMapIsNotTheJdkMap(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Map.java", "package pkg; public class Map<K, V> {}")
        .write("pkg/Glyph.java", "package pkg; public class Glyph {}")
        .write(
            "pkg/GlyphFactory.java",
            """
            package pkg;
            public class GlyphFactory {
              private final Map<String, Glyph> cache = new Map<>();
              public Glyph get(String key) { return cache.computeIfAbsent(key, k -> new Glyph()); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.FLYWEIGHT)).isEmpty();
  }

  /** Returns inside a lambda belong to the lambda, not to the factory method. */
  @Test
  void doesNotFlagFactoryMethodWhoseOnlyConcreteReturnIsInsideALambda(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Product.java", "package pkg; public interface Product {}")
        .write(
            "pkg/ConcreteProduct.java",
            "package pkg; public class ConcreteProduct implements Product {}")
        .write(
            "pkg/Factory.java",
            """
            package pkg;
            import java.util.function.Supplier;
            public class Factory {
              public Product make() {
                Supplier<Product> s = () -> { return new ConcreteProduct(); };
                return null;
              }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.FACTORY_METHOD)).isEmpty();
  }

  /** Every interface a holder's method implements is a Target, not only the first one found. */
  @Test
  void reportsEveryTargetWhoseMethodTheHolderImplements(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Runner.java", "package pkg; public interface Runner { void run(); }")
        .write("pkg/Job.java", "package pkg; public interface Job { void run(); }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { void old() {} }")
        .write(
            "pkg/Adapter.java",
            """
            package pkg;
            public class Adapter implements Runner, Job {
              private Legacy legacy;
              public void run() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a ->
                assertThat(a.classesFor(PatternRole.TARGET))
                    .containsExactlyInAnyOrder("pkg.Runner", "pkg.Job"));
  }

  /** A static field that is never assigned a new instance is not a Singleton's instance. */
  @Test
  void doesNotFlagSingletonWhoseInstanceFieldIsNeverCreated(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Foo.java",
            """
            package pkg;
            public class Foo {
              private static Foo instance;
              private Foo() {}
              public static Foo get() { return instance; }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.SINGLETON)).isEmpty();
  }

  /** A hook call inside a lambda still runs on {@code this}, so the template method counts it. */
  @Test
  void flagsTemplateMethodWhoseHookIsCalledInsideALambda(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            import java.util.List;
            public abstract class P {
              public void run(List<String> xs) { xs.forEach(x -> handle(x)); }
              protected abstract void handle(String s);
            }
            """)
        .write(
            "pkg/Q.java",
            "package pkg; public class Q extends P { protected void handle(String s) {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD))
        .singleElement()
        .satisfies(
            t -> assertThat(t.classesFor(PatternRole.ABSTRACT_TEMPLATE)).containsExactly("pkg.P"));
  }

  /**
   * A hook call inside an anonymous class that does not itself declare that method still runs on
   * the outer {@code this} (JLS §15.12.1), so the template method counts it.
   */
  @Test
  void flagsTemplateMethodWhoseHookIsCalledInsideAnAnonymousClassThatDoesNotShadowIt(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            public abstract class P {
              public void run() { Runnable r = new Runnable() { public void run() { step(); } }; }
              protected abstract void step();
            }
            """)
        .write("pkg/Q.java", "package pkg; public class Q extends P { protected void step() {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD))
        .singleElement()
        .satisfies(
            t -> assertThat(t.classesFor(PatternRole.ABSTRACT_TEMPLATE)).containsExactly("pkg.P"));
  }

  /**
   * An explicit {@code Outer.this.step()} call inside an anonymous class always runs on the
   * outer instance, so it counts even though the anonymous class has its own {@code step}.
   */
  @Test
  void flagsTemplateMethodWhoseHookIsCalledOnOuterThisInsideAnAnonymousClass(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            public abstract class P {
              public void run() {
                Runnable r = new Runnable() {
                  public void run() { P.this.step(); }
                  void step() {}
                };
              }
              protected abstract void step();
            }
            """)
        .write("pkg/Q.java", "package pkg; public class Q extends P { protected void step() {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD))
        .singleElement()
        .satisfies(
            t -> assertThat(t.classesFor(PatternRole.ABSTRACT_TEMPLATE)).containsExactly("pkg.P"));
  }

  /** A hook call inside an anonymous class that itself declares that method is shadowed. */
  @Test
  void doesNotFlagTemplateMethodWhoseHookIsShadowedByAnAnonymousClassOwnMethod(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            public abstract class P {
              public void run() {
                Runnable r = new Runnable() {
                  public void run() { step(); }
                  void step() {}
                };
              }
              protected abstract void step();
            }
            """)
        .write("pkg/Q.java", "package pkg; public class Q extends P { protected void step() {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD)).isEmpty();
  }

  /**
   * A hook call passed as a constructor argument to an anonymous class is not inside that class's
   * body, even though the class happens to declare a method of the same name.
   */
  @Test
  void flagsTemplateMethodWhoseHookIsCalledAsAnAnonymousClassConstructorArgument(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            import java.util.ArrayList;
            public abstract class P {
              public void run() { new ArrayList<String>(size()) { public int size() { return 0; } }; }
              protected abstract int size();
            }
            """)
        .write("pkg/Q.java", "package pkg; public class Q extends P { protected int size() { return 1; } }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD))
        .singleElement()
        .satisfies(
            t -> assertThat(t.classesFor(PatternRole.ABSTRACT_TEMPLATE)).containsExactly("pkg.P"));
  }

  /**
   * An outer-qualified call naming an intermediate local class, not {@code m}'s own class, defers
   * to that local class the same as an unqualified call would — so it is shadowed when the local
   * class declares its own method of that name.
   */
  @Test
  void doesNotFlagTemplateMethodWhoseHookIsShadowedByALocalClassNamedInAQualifiedThis(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/P.java",
            """
            package pkg;
            public abstract class P {
              public void run() {
                class L {
                  void step() {}
                  void call() { L.this.step(); }
                }
                new L().call();
              }
              protected abstract void step();
            }
            """)
        .write("pkg/Q.java", "package pkg; public class Q extends P { protected void step() {} }");

    assertThat(ofType(detector.detect(tempDir), PatternType.TEMPLATE_METHOD)).isEmpty();
  }

  /** Of two Targets where one extends the other, only the more specific one is reported. */
  @Test
  void reportsOnlyTheMostSpecificTargetWhenOneTargetExtendsAnother(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Foo.java", "package pkg; public interface Foo { void foo(); }")
        .write(
            "pkg/AbstractFoo.java",
            "package pkg; public abstract class AbstractFoo implements Foo { public void foo() {} }")
        .write("pkg/Legacy.java", "package pkg; public class Legacy { void old() {} }")
        .write(
            "pkg/Adapter.java",
            """
            package pkg;
            public class Adapter extends AbstractFoo {
              private Legacy legacy;
              public void foo() { legacy.old(); }
            }
            """);

    assertThat(ofType(detector.detect(tempDir), PatternType.ADAPTER))
        .singleElement()
        .satisfies(
            a -> assertThat(a.classesFor(PatternRole.TARGET)).containsExactly("pkg.AbstractFoo"));
  }
}
