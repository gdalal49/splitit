package app.expenses;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "app.expenses", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
    @ArchTest
    static final ArchRule identityDoesNotDependOnFeatureSlices = noClasses()
            .that().resideInAPackage("app.expenses.identity..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "app.expenses.collaboration..",
                    "app.expenses.expense..",
                    "app.expenses.finance..",
                    "app.expenses.fx..",
                    "app.expenses.activity..");

    @ArchTest
    static final ArchRule activityDependsOnlyOnIdentity = noClasses()
            .that().resideInAPackage("app.expenses.activity..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "app.expenses.collaboration..",
                    "app.expenses.expense..",
                    "app.expenses.finance..",
                    "app.expenses.fx..");

    @ArchTest
    static final ArchRule fxDoesNotDependOnExpenseFinanceOrActivity = noClasses()
            .that().resideInAPackage("app.expenses.fx..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "app.expenses.expense..",
                    "app.expenses.finance..",
                    "app.expenses.activity..");

    @ArchTest
    static final ArchRule expenseDoesNotDependOnFinance = noClasses()
            .that().resideInAPackage("app.expenses.expense..")
            .should().dependOnClassesThat().resideInAPackage("app.expenses.finance..");

    @ArchTest
    static final ArchRule collaborationDoesNotDependOnExpenseOrFx = noClasses()
            .that().resideInAPackage("app.expenses.collaboration..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "app.expenses.expense..",
                    "app.expenses.fx..");

    @ArchTest
    static final ArchRule controllersDoNotReturnJpaEntities = noMethods()
            .that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
            .or().areAnnotatedWith(RequestMapping.class)
            .should().haveRawReturnType(CanBeAnnotated.Predicates.annotatedWith(Entity.class));
}
