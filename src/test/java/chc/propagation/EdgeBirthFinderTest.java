package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EdgeBirthFinderTest {

  private final HistoryExtractor extractor = new HistoryExtractor();
  private final EdgeBirthFinder finder = new EdgeBirthFinder();

  @Test
  void edgeBirthIsTheOldestRevisionThatAlreadyReferencesTheServer() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Client.java", "package pkg; class Client {}").commit("add Client, no edge");
      repo.writeFile("pkg/Server.java", "package pkg; class Server {}").commit("add unrelated Server");
      repo.writeFile(
              "pkg/Client.java",
              "package pkg; class Client { private Server s = new Server(); }")
          .commit("Client starts using Server");
      String edgeCommitSha = repo.commits().get(2).getName();
      repo.writeFile(
              "pkg/Client.java",
              "package pkg; class Client { private Server s = new Server(); void go() { s.toString(); } }")
          .commit("Client keeps using Server");

      List<Transaction> transactions = extractor.extract(repo.workingDir());
      Map<String, Map<String, EdgeBirthFinder.Revision>> births =
          finder.findEdgeBirths(
              repo.workingDir(), transactions, Map.of("pkg.Client", Set.of("Server")));

      EdgeBirthFinder.Revision birth = births.get("pkg.Client").get("Server");
      assertThat(birth).isNotNull();
      assertThat(birth.sha()).isEqualTo(edgeCommitSha);
    }
  }

  @Test
  void edgeBirthIsAbsentWhenTheServerIsNeverReferenced() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Client.java", "package pkg; class Client {}").commit("add Client");
      repo.writeFile("pkg/Client.java", "package pkg; class Client { void m() {} }")
          .commit("modify Client, still no Server");

      List<Transaction> transactions = extractor.extract(repo.workingDir());
      Map<String, Map<String, EdgeBirthFinder.Revision>> births =
          finder.findEdgeBirths(
              repo.workingDir(), transactions, Map.of("pkg.Client", Set.of("Server")));

      assertThat(births.get("pkg.Client")).doesNotContainKey("Server");
    }
  }

  @Test
  void findEdgeBirthsIgnoresDeletionsAndNonJavaFiles() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Client.java", "package pkg; class Client { Server s; }")
          .commit("add Client referencing Server");
      String addCommitSha = repo.commits().get(0).getName();
      repo.writeFile("README.md", "# not java, mentions Server too").commit("add unrelated doc");
      repo.deleteFile("pkg/Client.java").commit("delete Client");

      List<Transaction> transactions = extractor.extract(repo.workingDir());
      Map<String, Map<String, EdgeBirthFinder.Revision>> births =
          finder.findEdgeBirths(
              repo.workingDir(), transactions, Map.of("pkg.Client", Set.of("Server")));

      EdgeBirthFinder.Revision birth = births.get("pkg.Client").get("Server");
      assertThat(birth).isNotNull();
      assertThat(birth.sha()).isEqualTo(addCommitSha);
    }
  }

  @Test
  void findEdgeBirthsTrustsTheTransactionsOwnFqnMapInsteadOfReparsingTheBlob() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Client.java", "this is not valid java but mentions Server")
          .commit("add unparsable Client referencing Server");
      String commitSha = repo.commits().get(0).getName();

      Transaction extracted = extractor.extract(repo.workingDir()).get(0);
      // HistoryExtractor's own parse of the invalid file failed, so its FQN map came back
      // empty — hand-supply one to prove findEdgeBirths trusts it instead of re-parsing the
      // blob itself with EntityExtractor/JavaParser.
      assertThat(extracted.topLevelFqnsByPath().get("pkg/Client.java")).isEmpty();
      Transaction withFqns =
          new Transaction(
              extracted.sha(),
              extracted.message(),
              extracted.commitTime(),
              extracted.parentCount(),
              extracted.changedFiles(),
              extracted.entities(),
              extracted.nestedTypeCount(),
              Map.of("pkg/Client.java", Set.of("pkg.Client")));

      Map<String, Map<String, EdgeBirthFinder.Revision>> births =
          finder.findEdgeBirths(
              repo.workingDir(), List.of(withFqns), Map.of("pkg.Client", Set.of("Server")));

      EdgeBirthFinder.Revision birth = births.get("pkg.Client").get("Server");
      assertThat(birth).isNotNull();
      assertThat(birth.sha()).isEqualTo(commitSha);
    }
  }

  @Test
  void findEdgeBirthsResolvesEachServerIndependentlyPerClient() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Client.java", "package pkg; class Client {}").commit("add Client, no edges");
      repo.writeFile(
              "pkg/Client.java", "package pkg; class Client { private Alpha a = new Alpha(); }")
          .commit("Client starts using Alpha");
      String alphaEdgeSha = repo.commits().get(1).getName();
      repo.writeFile(
              "pkg/Client.java",
              "package pkg; class Client { private Alpha a = new Alpha(); private Beta b = new Beta(); }")
          .commit("Client starts using Beta too");
      String betaEdgeSha = repo.commits().get(2).getName();

      List<Transaction> transactions = extractor.extract(repo.workingDir());
      Map<String, Map<String, EdgeBirthFinder.Revision>> births =
          finder.findEdgeBirths(
              repo.workingDir(), transactions, Map.of("pkg.Client", Set.of("Alpha", "Beta", "Gamma")));

      assertThat(births.get("pkg.Client").get("Alpha").sha()).isEqualTo(alphaEdgeSha);
      assertThat(births.get("pkg.Client").get("Beta").sha()).isEqualTo(betaEdgeSha);
      assertThat(births.get("pkg.Client")).doesNotContainKey("Gamma");
    }
  }
}
