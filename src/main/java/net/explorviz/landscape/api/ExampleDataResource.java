package net.explorviz.landscape.api;

import io.quarkus.arc.profile.UnlessBuildProfile;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.Path;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.explorviz.landscape.ogm.Application;
import net.explorviz.landscape.ogm.Branch;
import net.explorviz.landscape.ogm.Clazz;
import net.explorviz.landscape.ogm.Commit;
import net.explorviz.landscape.ogm.Directory;
import net.explorviz.landscape.ogm.FileRevision;
import net.explorviz.landscape.ogm.Function;
import net.explorviz.landscape.ogm.Landscape;
import net.explorviz.landscape.ogm.Repository;
import net.explorviz.landscape.repository.FilteredCommitMetricsService;
import net.explorviz.landscape.repository.StaticDependencyWriter;
import net.explorviz.landscape.repository.StaticStructureCache;
import org.jboss.resteasy.reactive.RestQuery;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/**
 * Contains dev-exclusive endpoints for populating the database with testing data without having to
 * run other ExplorViz services. Simply cURL endpoints or access them via browser.
 */
@UnlessBuildProfile("prod")
@Path("/example")
public class ExampleDataResource {

  @Inject SessionFactory sessionFactory;

  /** The examples write to the database directly, so every kept response may be outdated. */
  @Inject StaticStructureCache staticStructureCache;

  @Inject FilteredCommitMetricsService filteredCommitMetricsService;

  @Inject StaticDependencyWriter staticDependencyWriter;

  @GET
  @Path("/repo")
  @SuppressWarnings("unchecked")
  public String createTestingRepository(@RestQuery final String name) {
    final String repoName = name != null ? name : "hello-world";

    final Session session = sessionFactory.openSession();
    final Result result =
        session.query(
            """
            MERGE (l:Landscape {tokenId: "mytokenvalue"})
            MERGE (l)-[:CONTAINS]->(repo:Repository {name: $repoName})
            MERGE (repo)-[:CONTAINS]->(main:Branch {name: "main"})
            MERGE (repo)-[:CONTAINS]->(feature: Branch {name: "feature-a"})

            MERGE (repo)-[:CONTAINS]->(commit1:Commit {hash: "commit1", authorDate: 1000})
            MERGE (commit1)-[:BELONGS_TO]->(main)
            MERGE (repo)-[:CONTAINS]->(commit2:Commit {hash: "commit2", authorDate: 2000})
            MERGE (commit2)-[:BELONGS_TO]->(main)
            MERGE (commit2)-[:HAS_FIRST_PARENT]->(commit1)
            MERGE (repo)-[:CONTAINS]->(commit3:Commit {hash: "commit3", authorDate: 3000})
            MERGE (commit3)-[:BELONGS_TO]->(feature)
            MERGE (commit3)-[:HAS_FIRST_PARENT]->(commit2)

            MERGE (l)-[:CONTAINS]->(app:Application {name: $repoName})
            MERGE (app)-[:HAS_ROOT]->(rootDir:Directory {name: $repoName})
            MERGE (rootDir)-[:CONTAINS]->(d1:Directory {name: "net"})
            MERGE (d1)-[:CONTAINS]->(d2:Directory {name: "explorviz"})
            MERGE (d2)-[:CONTAINS]->(outerDir:Directory {name: "persistence"})
            MERGE (outerDir)-[:CONTAINS]->(innerDir:Directory {name: "innerpackage"})

            MERGE (outerDir)-[:CONTAINS]->(file1:FileRevision {name: "ClassA.java"})
            MERGE (file1)-[:CONTAINS]->(class1:Clazz {name: "ClassA"})
            MERGE (outerDir)-[:CONTAINS]->(file2:FileRevision {name: "ClassB.java"})
            MERGE (file2)-[:CONTAINS]->(class2:Clazz {name: "ClassB"})
            MERGE (outerDir)-[:CONTAINS]->(file2modified:FileRevision {name: "ClassB.java"})
            MERGE (file2modified)-[:CONTAINS]->(class2modified:Clazz {name: "ClassB"})
            MERGE (innerDir)-[:CONTAINS]->(file3:FileRevision {name: "ClassC.java"})
            MERGE (file3)-[:CONTAINS]->(class3:Clazz {name: "ClassC"})

            MERGE (repo)-[:HAS_ROOT]->(rootDir)
            MERGE (commit1)-[:CONTAINS]->(file1)
            MERGE (commit2)-[:CONTAINS]->(file1)
            MERGE (commit2)-[:CONTAINS]->(file2)
            MERGE (commit3)-[:CONTAINS]->(file2modified)
            MERGE (commit3)-[:CONTAINS]->(file3)

            RETURN
              [file1, file2, file2modified, file3] AS files,
              [class1, class2, class2modified, class3] AS classes;
            """,
            Map.of("repoName", repoName));

    result
        .queryResults()
        .forEach(
            qr -> {
              final List<FileRevision> files = (List<FileRevision>) qr.get("files");
              final List<Clazz> classes = (List<Clazz>) qr.get("classes");

              files.forEach(
                  f -> {
                    addFunctionsToFile(f);
                    addRandomFileMetrics(f);
                    session.save(f);
                  });

              classes.forEach(
                  c -> {
                    addFunctionsToClass(c);
                    addRandomClassMetrics(c);
                    session.save(c);
                  });
            });

    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Successfully created example \"repo\"";
  }

  @GET
  @Path("/staticDependencies")
  @SuppressWarnings("unchecked")
  public String createTestingStaticDependencies(@RestQuery final String name) {
    final String repoName = name != null ? name : "static-dependencies-example";

    final Session session = sessionFactory.openSession();
    final Result result =
        session.query(
            """
            MERGE (l:Landscape {tokenId: "mytokenvalue"})
            MERGE (l)-[:CONTAINS]->(repo:Repository {name: $repoName})
            MERGE (repo)-[:CONTAINS]->(main:Branch {name: "main"})
            MERGE (repo)-[:CONTAINS]->(feature:Branch {name: "feature-a"})

            MERGE (repo)-[:CONTAINS]->(commit1:Commit {hash: "commit1", authorDate: 1000})
            MERGE (commit1)-[:BELONGS_TO]->(main)
            MERGE (repo)-[:CONTAINS]->(commit2:Commit {hash: "commit2", authorDate: 2000})
            MERGE (commit2)-[:BELONGS_TO]->(main)
            MERGE (commit2)-[:HAS_PARENT]->(commit1)
            MERGE (repo)-[:CONTAINS]->(commit3:Commit {hash: "commit3", authorDate: 3000})
            MERGE (commit3)-[:BELONGS_TO]->(feature)
            MERGE (commit3)-[:HAS_PARENT]->(commit2)

            MERGE (l)-[:CONTAINS]->(app:Application {name: $repoName})
            MERGE (app)-[:HAS_ROOT]->(rootDir:Directory {name: $repoName})
            MERGE (rootDir)-[:CONTAINS]->(d1:Directory {name: "net"})
            MERGE (d1)-[:CONTAINS]->(d2:Directory {name: "explorviz"})
            MERGE (d2)-[:CONTAINS]->(serviceDir:Directory {name: "service"})
            MERGE (d2)-[:CONTAINS]->(repositoryDir:Directory {name: "repository"})
            MERGE (d2)-[:CONTAINS]->(modelDir:Directory {name: "model"})
            MERGE (d2)-[:CONTAINS]->(utilDir:Directory {name: "util"})
            MERGE (d2)-[:CONTAINS]->(controllerDir:Directory {name: "controller"})

            MERGE (serviceDir)-[:CONTAINS]->(innerServiceDir:Directory {name: "impl"})

            MERGE (serviceDir)-[:CONTAINS]->(file1:FileRevision {name: "UserService.java"})
            MERGE (file1)-[:CONTAINS]->(class1:Clazz {name: "UserService"})
            MERGE (serviceDir)-[:CONTAINS]->(file2:FileRevision {name: "OrderService.java"})
            MERGE (file2)-[:CONTAINS]->(class2:Clazz {name: "OrderService"})
            MERGE (serviceDir)-[:CONTAINS]->(file3:FileRevision {name: "PaymentService.java"})
            MERGE (file3)-[:CONTAINS]->(class3:Clazz {name: "PaymentService"})
            MERGE (innerServiceDir)-[:CONTAINS]->(file4:FileRevision {name: "UserServiceImpl.java"})
            MERGE (file4)-[:CONTAINS]->(class4:Clazz {name: "UserServiceImpl"})
            MERGE (innerServiceDir)-[:CONTAINS]->(file5:FileRevision {name: "OrderServiceImpl.java"})
            MERGE (file5)-[:CONTAINS]->(class5:Clazz {name: "OrderServiceImpl"})

            MERGE (repositoryDir)-[:CONTAINS]->(file6:FileRevision {name: "UserRepository.java"})
            MERGE (file6)-[:CONTAINS]->(class6:Clazz {name: "UserRepository"})
            MERGE (repositoryDir)-[:CONTAINS]->(file7:FileRevision {name: "OrderRepository.java"})
            MERGE (file7)-[:CONTAINS]->(class7:Clazz {name: "OrderRepository"})
            MERGE (repositoryDir)-[:CONTAINS]->(file8:FileRevision {name: "PaymentRepository.java"})
            MERGE (file8)-[:CONTAINS]->(class8:Clazz {name: "PaymentRepository"})

            MERGE (modelDir)-[:CONTAINS]->(file9:FileRevision {name: "User.java"})
            MERGE (file9)-[:CONTAINS]->(class9:Clazz {name: "User"})
            MERGE (class9)-[:CONTAINS]->(admin:Clazz {name: "Admin"})
            MERGE (modelDir)-[:CONTAINS]->(file10:FileRevision {name: "Order.java"})
            MERGE (file10)-[:CONTAINS]->(class10:Clazz {name: "Order"})
            MERGE (modelDir)-[:CONTAINS]->(file11:FileRevision {name: "Payment.java"})
            MERGE (file11)-[:CONTAINS]->(class11:Clazz {name: "Payment"})
            MERGE (class11)-[:CONTAINS]->(:Clazz {name: "Listener"})
            MERGE (modelDir)-[:CONTAINS]->(file12:FileRevision {name: "BaseEntity.java"})
            MERGE (file12)-[:CONTAINS]->(class12:Clazz {name: "BaseEntity"})

            MERGE (utilDir)-[:CONTAINS]->(file13:FileRevision {name: "DateUtil.java"})
            MERGE (file13)-[:CONTAINS]->(class13:Clazz {name: "DateUtil"})
            MERGE (utilDir)-[:CONTAINS]->(file14:FileRevision {name: "ValidationUtil.java"})
            MERGE (file14)-[:CONTAINS]->(class14:Clazz {name: "ValidationUtil"})

            MERGE (controllerDir)-[:CONTAINS]->(file15:FileRevision {name: "UserController.java"})
            MERGE (file15)-[:CONTAINS]->(class15:Clazz {name: "UserController"})
            MERGE (controllerDir)-[:CONTAINS]->(file16:FileRevision {name: "OrderController.java"})
            MERGE (file16)-[:CONTAINS]->(class16:Clazz {name: "OrderController"})

            MERGE (repo)-[:HAS_ROOT]->(rootDir)

            MERGE (commit1)-[:CONTAINS]->(file9)
            MERGE (commit1)-[:CONTAINS]->(file10)
            MERGE (commit1)-[:CONTAINS]->(file12)

            MERGE (commit2)-[:CONTAINS]->(file1)
            MERGE (commit2)-[:CONTAINS]->(file2)
            MERGE (commit2)-[:CONTAINS]->(file3)
            MERGE (commit2)-[:CONTAINS]->(file4)
            MERGE (commit2)-[:CONTAINS]->(file5)
            MERGE (commit2)-[:CONTAINS]->(file6)
            MERGE (commit2)-[:CONTAINS]->(file7)
            MERGE (commit2)-[:CONTAINS]->(file8)
            MERGE (commit2)-[:CONTAINS]->(file9)
            MERGE (commit2)-[:CONTAINS]->(file10)
            MERGE (commit2)-[:CONTAINS]->(file11)
            MERGE (commit2)-[:CONTAINS]->(file12)
            MERGE (commit2)-[:CONTAINS]->(file13)
            MERGE (commit2)-[:CONTAINS]->(file14)

            MERGE (commit3)-[:CONTAINS]->(file15)
            MERGE (commit3)-[:CONTAINS]->(file16)
            MERGE (commit3)-[:CONTAINS]->(file1)
            MERGE (commit3)-[:CONTAINS]->(file2)
            MERGE (commit3)-[:CONTAINS]->(file3)
            MERGE (commit3)-[:CONTAINS]->(file9)
            MERGE (commit3)-[:CONTAINS]->(file10)
            MERGE (commit3)-[:CONTAINS]->(file11)
            MERGE (commit3)-[:CONTAINS]->(file12)

            // The analysis data the static dependencies are resolved from: import names,
            // superclasses, implemented interfaces, field types and outgoing method calls.
            SET class4.superclassFqns = ["UserService"],
                class5.superclassFqns = ["OrderService"],
                class9.superclassFqns = ["BaseEntity"],
                class10.superclassFqns = ["BaseEntity"],
                class11.superclassFqns = ["BaseEntity"],
                // An inner class extending the class of its own file
                admin.superclassFqns = ["User"],
                class4.implementedInterfaces = ["UserService"],
                class5.implementedInterfaces = ["OrderService"],
                // An inner interface of another file
                class10.implementedInterfaces = ["net.explorviz.model.Payment.Listener"],
                file1.importNames = ["net.explorviz.repository.UserRepository",
                  "net.explorviz.model.User", "net.explorviz.util.DateUtil"],
                file2.importNames = ["net.explorviz.repository.OrderRepository",
                  "net.explorviz.model.Order", "net.explorviz.util.DateUtil"],
                file3.importNames = ["net.explorviz.repository.PaymentRepository",
                  "net.explorviz.model.Payment", "net.explorviz.util.ValidationUtil"],
                file4.importNames = ["net.explorviz.repository.UserRepository",
                  "net.explorviz.model.User"],
                file5.importNames = ["net.explorviz.repository.OrderRepository",
                  "net.explorviz.model.Order"],
                file15.importNames = ["net.explorviz.service.UserService",
                  "net.explorviz.model.User"],
                file16.importNames = ["net.explorviz.service.OrderService",
                  "net.explorviz.model.Order"]

            MERGE (class1)-[:CONTAINS]->(:Field {name: "user", type: "User"})
            MERGE (class2)-[:CONTAINS]->(:Field {name: "order", type: "Order"})
            MERGE (class3)-[:CONTAINS]->(:Field {name: "payment", type: "Payment"})
            MERGE (class15)-[:CONTAINS]->(:Field {name: "users", type: "java.util.List<User>"})
            MERGE (class16)-[:CONTAINS]->(:Field {name: "orders", type: "java.util.List<Order>"})

            // Outgoing method calls name the called class, method and number of arguments.
            MERGE (class1)-[:CONTAINS]->(findUser:Function {name: "findUser",
              outgoingMethodCalls: ["UserServiceImpl#findUser/1"]})
            MERGE (class2)-[:CONTAINS]->(createOrder:Function {name: "createOrder",
              outgoingMethodCalls: ["OrderServiceImpl#createOrder/0",
                "PaymentService#processPayment/0"]})
            MERGE (class3)-[:CONTAINS]->(processPayment:Function {name: "processPayment",
              outgoingMethodCalls: ["UserServiceImpl#findUser/1", "Payment#Payment/0",
                "PaymentService#processPayment/0"]})
            MERGE (class15)-[:CONTAINS]->(:Function {name: "handleRequest",
              outgoingMethodCalls: ["UserService#findUser"]})
            MERGE (class16)-[:CONTAINS]->(:Function {name: "handleOrder",
              outgoingMethodCalls: ["OrderService#createOrder/0", "OrderService#missing/0"]})
            // UserServiceImpl overloads findUser: only the one with one parameter is called.
            CREATE (class4)-[:CONTAINS]->(:Function {name: "findUser"})
              -[:CONTAINS]->(:Parameter {name: "id", type: "long"})
            CREATE (class4)-[:CONTAINS]->(:Function {name: "findUser"})
            MERGE (class5)-[:CONTAINS]->(:Function {name: "createOrder"})
            MERGE (class11)-[:CONTAINS]->(:Function {name: "Payment", constructor: true})

            RETURN
              [file1, file2, file3, file4, file5, file6, file7, file8,
               file9, file10, file11, file12, file13, file14, file15, file16] AS files,
              [class1, class2, class3, class4, class5, class6, class7, class8,
               class9, class10, class11, class12, class13, class14, class15, class16] AS classes;
            """,
            Map.of("repoName", repoName));

    result
        .queryResults()
        .forEach(
            qr -> {
              final List<FileRevision> files = (List<FileRevision>) qr.get("files");
              final List<Clazz> classes = (List<Clazz>) qr.get("classes");

              files.forEach(
                  f -> {
                    addFunctionsToFile(f);
                    addRandomFileMetrics(f);
                    session.save(f);
                  });

              classes.forEach(
                  c -> {
                    addFunctionsToClass(c);
                    addRandomClassMetrics(c);
                    session.save(c);
                  });
            });

    // The commits are complete, so their dependencies can be stored as relationships.
    session
        .query(
            """
            MATCH (:Landscape {tokenId: "mytokenvalue"})-[:CONTAINS]->(:Repository {name: $repoName})
              -[:CONTAINS]->(c:Commit)
            RETURN id(c) AS commitId
            """,
            Map.of("repoName", repoName))
        .queryResults()
        .forEach(
            row ->
                staticDependencyWriter.writeForCommit(
                    session, ((Number) row.get("commitId")).longValue()));

    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Successfully created example \"staticDependencies\"";
  }

  @SuppressWarnings("unchecked")
  public void createTestingRepositoryDifferentBranchPoint(final String name) {
    final String repoName = name != null ? name : "hello-underworld";

    final Session session = sessionFactory.openSession();
    final Result result =
        session.query(
            """
            MERGE (l:Landscape {tokenId: "mytokenvalue"})
            MERGE (l)-[:CONTAINS]->(repo:Repository {name: $repoName})
            MERGE (repo)-[:CONTAINS]->(main:Branch {name: "main"})
            MERGE (repo)-[:CONTAINS]->(feature: Branch {name: "feature-a"})

            MERGE (repo)-[:CONTAINS]->(commit1:Commit {hash: "commit1", authorDate: 1000})
            MERGE (commit1)-[:BELONGS_TO]->(main)
            MERGE (repo)-[:CONTAINS]->(commit2:Commit {hash: "commit2", authorDate: 2000})
            MERGE (commit2)-[:BELONGS_TO]->(feature)
            MERGE (commit2)-[:HAS_FIRST_PARENT]->(commit1)
            MERGE (repo)-[:CONTAINS]->(commit3:Commit {hash: "commit3", authorDate: 3000})
            MERGE (commit3)-[:BELONGS_TO]->(main)
            MERGE (commit3)-[:HAS_FIRST_PARENT]->(commit1)

            MERGE (l)-[:CONTAINS]->(app:Application {name: $repoName})
            MERGE (app)-[:HAS_ROOT]->(rootDir:Directory {name: $repoName})
            MERGE (rootDir)-[:CONTAINS]->(d1:Directory {name: "net"})
            MERGE (d1)-[:CONTAINS]->(d2:Directory {name: "explorviz"})
            MERGE (d2)-[:CONTAINS]->(outerDir:Directory {name: "persistence"})
            MERGE (outerDir)-[:CONTAINS]->(innerDir:Directory {name: "innerpackage"})

            MERGE (outerDir)-[:CONTAINS]->(file1:FileRevision {name: "ClassA.java"})
            MERGE (file1)-[:CONTAINS]->(class1:Clazz {name: "ClassA"})
            MERGE (outerDir)-[:CONTAINS]->(file2:FileRevision {name: "ClassB.java"})
            MERGE (file2)-[:CONTAINS]->(class2:Clazz {name: "ClassB"})
            MERGE (outerDir)-[:CONTAINS]->(file2modified:FileRevision {name: "ClassB.java"})
            MERGE (file2modified)-[:CONTAINS]->(class2modified:Clazz {name: "ClassB"})
            MERGE (innerDir)-[:CONTAINS]->(file3:FileRevision {name: "ClassC.java"})
            MERGE (file3)-[:CONTAINS]->(class3:Clazz {name: "ClassC"})

            MERGE (repo)-[:HAS_ROOT]->(rootDir)
            MERGE (commit1)-[:CONTAINS]->(file1)
            MERGE (commit2)-[:CONTAINS]->(file1)
            MERGE (commit2)-[:CONTAINS]->(file2)
            MERGE (commit3)-[:CONTAINS]->(file2modified)
            MERGE (commit3)-[:CONTAINS]->(file3)

            RETURN
              [file1, file2, file2modified, file3] AS files,
              [class1, class2, class2modified, class3] AS classes;
            """,
            Map.of("repoName", repoName));

    result
        .queryResults()
        .forEach(
            qr -> {
              final List<FileRevision> files = (List<FileRevision>) qr.get("files");
              final List<Clazz> classes = (List<Clazz>) qr.get("classes");

              files.forEach(
                  f -> {
                    addFunctionsToFile(f);
                    addRandomFileMetrics(f);
                    session.save(f);
                  });

              classes.forEach(
                  c -> {
                    addFunctionsToClass(c);
                    addRandomClassMetrics(c);
                    session.save(c);
                  });
            });
  }

  @GET
  @Path("/monorepo")
  public String createTestingMonorepo() {
    final Landscape landscape = new Landscape("mytokenvalue");

    final Repository repository = new Repository("monorepo");
    landscape.addRepository(repository);

    final Branch branch1 = new Branch("main");
    final Branch branch2 = new Branch("feature-a");
    repository.addBranch(branch1);
    repository.addBranch(branch2);

    final Commit commit1 = new Commit("commit1");
    final Commit commit2 = new Commit("commit2");
    final Commit commit3 = new Commit("commit3");
    commit1.setBranch(branch1);
    commit1.setAuthorDate(Instant.ofEpochMilli(1000));
    commit2.setBranch(branch1);
    commit2.setFirstParentCommit(commit1);
    commit2.setAuthorDate(Instant.ofEpochMilli(1000));
    commit3.setBranch(branch2);
    commit3.setFirstParentCommit(commit1);
    commit1.setAuthorDate(Instant.ofEpochMilli(1500));
    repository.addCommit(commit1);
    repository.addCommit(commit2);
    repository.addCommit(commit3);

    final Application application1 = new Application("app-one");
    final Application application2 = new Application("app-two");
    landscape.addApplication(application1);
    landscape.addApplication(application2);

    final Directory repoRoot = new Directory("monorepo");
    repository.setRootDirectory(repoRoot);
    repoRoot.addFileRevision(new FileRevision("README.md"));

    Directory appOneDir = new Directory("app-one");
    Directory appTwoDir = new Directory("app-two");

    application1.setRootDirectory(appOneDir);
    application2.setRootDirectory(appTwoDir);

    repoRoot.addSubdirectory(appOneDir);
    repoRoot.addSubdirectory(appTwoDir);

    final String[] appOneDirNames = {"net", "explorviz", "appone"};
    final String[] appTwoDirNames = {"net", "explorviz", "apptwo"};

    for (final String dirName : appOneDirNames) {
      final Directory newDir = new Directory(dirName);
      appOneDir.addSubdirectory(newDir);
      appOneDir = newDir;
    }

    for (final String dirName : appTwoDirNames) {
      final Directory newDir = new Directory(dirName);
      appTwoDir.addSubdirectory(newDir);
      appTwoDir = newDir;
    }

    final FileRevision fileA1 = new FileRevision("ClassA.java");
    final FileRevision fileB1 = new FileRevision("ClassB.java");
    final FileRevision fileB1Modified = new FileRevision("ClassB.java");
    final FileRevision fileA2 = new FileRevision("ClassA.java");
    final FileRevision fileB2 = new FileRevision("ClassB.java");
    appOneDir.addFileRevision(fileA1);
    appOneDir.addFileRevision(fileB1);
    appOneDir.addFileRevision(fileB1Modified);
    appTwoDir.addFileRevision(fileA2);
    appTwoDir.addFileRevision(fileB2);
    commit1.addFileRevision(fileA1);
    commit1.addFileRevision(fileA2);
    commit1.addFileRevision(fileB1);
    commit1.addFileRevision(fileB2);
    commit2.addFileRevision(fileA1);
    commit2.addFileRevision(fileA2);
    commit3.addFileRevision(fileA1);
    commit3.addFileRevision(fileB1Modified);
    commit3.addFileRevision(fileA2);
    commit3.addFileRevision(fileB2);
    List.of(fileA1, fileA2, fileB1, fileB2)
        .forEach(
            f -> {
              addFunctionsToFile(f);
              addRandomFileMetrics(f);
            });

    final Session session = sessionFactory.openSession();
    session.save(List.of(landscape, application1, application2));

    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Successfully created example \"monorepo\"";
  }

  /** Code-agent analysis of spring-petclinic repository, limited to the two latest commits. */
  @GET
  @Path("/petclinic-static")
  public String createPetclinicStatic() {
    final String resourceFilePath = "example-data/petclinic-static.cypher";
    executeCypherFile(resourceFilePath);
    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Successfully created example \"petclinic-static\"";
  }

  @GET
  @Path("/purge")
  public String purgeDatabase() {
    final Session session = sessionFactory.openSession();
    session.purgeDatabase();
    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Database purge successful";
  }

  private void addFunctionsToFile(final FileRevision fileRevision) {
    fileRevision.addFunction(new Function("doSomething"));
    fileRevision.addFunction(new Function("findObject"));
    fileRevision.addFunction(new Function("tryMyBest"));
  }

  private void addFunctionsToClass(final Clazz clazz) {
    clazz.addFunction(new Function("performClassMethod"));
    clazz.addFunction(new Function("encapsulateParent"));
    clazz.addFunction(new Function("inheritInterface"));
  }

  private void addRandomFileMetrics(final FileRevision fileRevision) {
    fileRevision.setMetrics(
        Map.ofEntries(
            Map.entry("lcom4", Math.floor(Math.random() * 5)),
            Map.entry("lineCount", Math.floor(Math.random() * 250)),
            Map.entry("cyclomaticComplexity", Math.floor(Math.random() * 10)),
            Map.entry("averageCyclomaticComplexity", Math.floor(Math.random() * 10))));
  }

  private void addRandomClassMetrics(final Clazz clazz) {
    clazz.setMetrics(
        Map.ofEntries(
            Map.entry("lcom4", Math.floor(Math.random() * 5)),
            Map.entry("lineCount", Math.floor(Math.random() * 250)),
            Map.entry("cyclomaticComplexity", Math.floor(Math.random() * 10)),
            Map.entry("averageCyclomaticComplexity", Math.floor(Math.random() * 10))));
  }

  /**
   * Executes all Cypher statements in the given file. Each statement is expected to be separated by
   * semicolon. Lines starting with // and empty lines are ignored.
   */
  private void executeCypherFile(final String resourceFilePath) {
    final InputStream fileInputStream =
        Thread.currentThread().getContextClassLoader().getResourceAsStream(resourceFilePath);
    if (fileInputStream == null) {
      throw new InternalServerErrorException(
          "Requested resource file could not be found: " + resourceFilePath);
    }
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(fileInputStream, StandardCharsets.UTF_8))) {
      final String[] cypherStatements =
          reader
              .lines()
              .filter(l -> !l.startsWith("//") && !l.isBlank())
              .collect(Collectors.joining(" "))
              .split(";");
      reader.close();
      final Session session = sessionFactory.openSession();
      session.purgeDatabase();
      Arrays.stream(cypherStatements).forEach(s -> session.query(s, Map.of()));
    } catch (final IOException e) {
      throw new InternalServerErrorException(
          "Failed to load example cypher file: " + e.getMessage(), e);
    }
  }

  @GET
  @Path("/multirepo")
  public String createTestingMultiRepo() {
    createTestingRepository("hello-world");
    createTestingRepositoryDifferentBranchPoint("hello-underworld");
    staticStructureCache.invalidateAll();
    filteredCommitMetricsService.invalidateAll();
    return "Successfully created example \"multirepo\"";
  }
}
