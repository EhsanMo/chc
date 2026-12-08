package chc.hotspot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HotspotFindingTest {

  @Test
  void membersIterateInSortedOrderRegardlessOfInsertionOrder() {
    Set<String> inserted = new LinkedHashSet<>(List.of("pkg.Zeta", "pkg.Alpha", "pkg.Mid"));

    HotspotFinding finding = new HotspotFinding(HotspotType.CLIQUE, inserted);

    assertThat(finding.members()).containsExactly("pkg.Alpha", "pkg.Mid", "pkg.Zeta");
  }
}
