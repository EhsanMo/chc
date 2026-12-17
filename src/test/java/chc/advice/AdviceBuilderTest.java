package chc.advice;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdviceBuilderTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "org.x.FooTest",
        "org.x.FooTests",
        "org.x.FooIT",
        "org.x.FooTestCase",
        "org.x.TestElf",
        "org.x.TestConnections",
        "org.x.Test",
        "org.x.StubResultSet",
        "org.x.MockClock",
        "org.x.FakeRepo",
        "org.x.FooTest$Inner",
        "org.x.FooTest.Inner",
        "org.x.Outer$StubThing",
        "org.x.mocks.Recorder",
        "org.x.test.Util",
        "org.x.testutil.Util",
        "org.x.fixtures.Data",
        "gatling.simulations.LoadSim"
      })
  void testCodeIsExcluded(String fqn) {
    assertThat(AdviceBuilder.isExcluded(fqn)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "org.x.Testimonial",
        "org.x.Stubborn",
        "org.x.Mockery",
        "org.x.Fakery",
        "org.x.OrderService",
        "org.x.Outer$Inner",
        "org.x.Outer.Inner",
        "org.x.latest.Thing",
        "org.x.Contest"
      })
  void productionCodeIsKept(String fqn) {
    assertThat(AdviceBuilder.isExcluded(fqn)).isFalse();
  }
}
