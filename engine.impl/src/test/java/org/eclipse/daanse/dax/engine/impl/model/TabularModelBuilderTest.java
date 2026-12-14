/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   dbulahov - initial
 */
package org.eclipse.daanse.dax.engine.impl.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.daanse.dax.engine.impl.OlapMocks.dimension;
import static org.eclipse.daanse.dax.engine.impl.OlapMocks.hierarchy;
import static org.eclipse.daanse.dax.engine.impl.OlapMocks.level;
import static org.eclipse.daanse.dax.engine.impl.OlapMocks.measure;
import static org.eclipse.daanse.dax.engine.impl.OlapMocks.property;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.assertj.core.groups.Tuple;
import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.api.element.StoredMeasure;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.tabular.ColumnKind;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.function.ParenthesesFunction;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.HierarchyExpression;
import org.eclipse.daanse.olap.api.query.component.NumericLiteral;
import org.eclipse.daanse.olap.api.query.component.MemberExpression;
import org.eclipse.daanse.olap.api.query.component.ResolvedFunCall;
import org.eclipse.daanse.mdx.model.api.expression.operation.FunctionOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.InfixOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.MethodOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.OperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.ParenthesesOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.PlainPropertyOperationAtom;
import org.eclipse.daanse.mdx.model.api.expression.operation.PrefixOperationAtom;
import org.junit.jupiter.api.Test;

class TabularModelBuilderTest {

    @Test
    void dimensionsBecomeTablesWithAColumnPerAttributeAndGroupsTablesOfMeasures() {
        CatalogReader reader = mock(CatalogReader.class);
        Cube cube = mock(Cube.class);
        when(cube.getName()).thenReturn("Sales");
        Dimension measures = dimension("Measures", true);
        Dimension product = dimension("Product", false);
        when(reader.getCubeDimensions(cube)).thenReturn(List.of(measures, product));
        Hierarchy main = hierarchy("ProductHierarchy", "[Product].[ProductHierarchy]");
        Hierarchy alternative = hierarchy("Alt", "[Product].[Alt]");
        when(reader.getDimensionHierarchies(product)).thenReturn(List.of(main, alternative));
        Level category = level("Category", "[Product].[ProductHierarchy].[Category]", 1);
        List<Level> mainLevels = List.of(level("(All)", "[Product].[ProductHierarchy].[(All)]", 0), category,
                level("Subcategory", "[Product].[ProductHierarchy].[Subcategory]", 2));
        // the level of the other hierarchy over the same key is the same attribute: one column
        Level alternativeCategory = level("Category", "[Product].[Alt].[Category]", 1);
        when(alternativeCategory.attribute()).thenReturn(category);
        when(reader.getHierarchyLevels(main)).thenReturn(mainLevels);
        when(reader.getHierarchyLevels(alternative)).thenReturn(List.of(alternativeCategory));
        mainLevels.forEach(level -> when(level.getHierarchy()).thenReturn(main));
        when(alternativeCategory.getHierarchy()).thenReturn(alternative);
        Member sales = measure("Sales Amount");
        Member secret = measure("Secret");
        when(secret.isVisible()).thenReturn(false);
        when(cube.getMeasures()).thenReturn(List.of(sales, secret));

        TabularModel model = TabularModelBuilder.build(reader, cube);

        assertThat(model.cube()).isEqualTo("[Sales]");
        assertThat(model.tables()).containsOnlyKeys("Product", "Sales", "Measures");
        assertThat(model.table("PRODUCT").orElseThrow().columns()).containsExactly(
                new ModelColumn("Product", "Category", "[Product].[Alt]", "[Product].[Alt].[Category]", 1,
                        DaxType.STRING),
                new ModelColumn("Product", "Subcategory", "[Product].[ProductHierarchy]",
                        "[Product].[ProductHierarchy].[Subcategory]", 2, DaxType.STRING),
                new ModelColumn("Product", "Subcategory.UniqueName", "[Product].[ProductHierarchy]",
                        "[Product].[ProductHierarchy].[Subcategory]", 2, DaxType.STRING,
                        Optional.of("MEMBER_UNIQUE_NAME"), ColumnKind.UNIQUE_NAME));
        assertThat(model.table("Sales").orElseThrow().columns()).as("measures are no columns").isEmpty();
        // a hidden measure is still asked for by its name
        assertThat(model.measures()).containsOnlyKeys("Sales Amount", "Secret");
        assertThat(model.measure("sales amount")).contains(new ModelMeasure("Sales Amount", "[Measures].[Sales Amount]", true, DaxType.DECIMAL));
    }

    @Test
    void theOldNamesOfDimensionHierarchyAndLevelAreGone() {
        ModelColumn category = new ModelColumn("Product", "Category", "[Product].[Product]",
                "[Product].[Product].[Category]", 1, DaxType.STRING);
        ModelTable table = new ModelTable("Product", List.of(category));

        assertThat(table.column("category")).contains(category);
        assertThat(table.column("Product.Product.Category")).isEmpty();
    }

    @Test
    void aKeyApartFromTheNameItsValueAndItsPropertiesAreReadFromTheMembersProperties() {
        CatalogReader reader = mock(CatalogReader.class);
        Cube cube = mock(Cube.class);
        when(cube.getName()).thenReturn("Boats");
        Dimension start = dimension("Start", false);
        when(reader.getCubeDimensions(cube)).thenReturn(List.of(start));
        Hierarchy hierarchy = hierarchy("Start", "[Start].[Start]");
        when(reader.getDimensionHierarchies(start)).thenReturn(List.of(hierarchy));
        Level lake = level("Lake", "[Start].[Start].[Lake]", 1);
        Level pier = level("Pier", "[Start].[Start].[Pier]", 2);
        when(pier.isUnique()).thenReturn(true);
        when(pier.namedApartFromKey()).thenReturn(true);
        when(pier.keyPartTypes()).thenReturn(List.of(Property.Datatype.TYPE_INTEGER));
        when(pier.hasValueColumn()).thenReturn(true);
        when(pier.valueApartFromName()).thenReturn(true);
        when(pier.memberValueType()).thenReturn(Property.Datatype.TYPE_INTEGER);
        Property[] properties = { property("Shore", false), property("Berths", false, Property.Datatype.TYPE_INTEGER),
                property("$key", false), property("Key", true) };
        when(pier.getProperties()).thenReturn(properties);
        when(lake.getKeyColumnType()).thenReturn(Property.Datatype.TYPE_STRING);
        when(reader.getHierarchyLevels(hierarchy)).thenReturn(List.of(lake, pier));
        when(cube.getMeasures()).thenReturn(List.of());

        ModelTable table = TabularModelBuilder.build(reader, cube).table("Start").orElseThrow();

        assertThat(table.columns()).extracting(ModelColumn::name, ModelColumn::kind, ModelColumn::property,
                ModelColumn::type).containsExactly(
                        Tuple.tuple("Lake", ColumnKind.NAME, Optional.empty(), DaxType.STRING),
                        Tuple.tuple("Pier.Key0", ColumnKind.KEY, Optional.of("KEY0"), DaxType.INTEGER),
                        Tuple.tuple("Pier", ColumnKind.NAME, Optional.empty(), DaxType.STRING),
                        Tuple.tuple("Pier.Value", ColumnKind.VALUE, Optional.of("MEMBER_VALUE"), DaxType.INTEGER),
                        Tuple.tuple("Pier.Shore", ColumnKind.PROPERTY, Optional.of("Shore"), DaxType.STRING),
                        Tuple.tuple("Pier.Berths", ColumnKind.PROPERTY, Optional.of("Berths"), DaxType.INTEGER));
        assertThat(table.column("Pier.Key0").orElseThrow().ofTheMember()).isTrue();
        assertThat(table.column("Pier.Value").orElseThrow().ofTheMember()).as("members may share a value").isFalse();
    }

    @Test
    void aNameThatIsTheKeyIsTypedAndReadAsTheKey() {
        CatalogReader reader = mock(CatalogReader.class);
        Cube cube = mock(Cube.class);
        when(cube.getName()).thenReturn("Boats");
        Dimension time = dimension("Time", false);
        when(reader.getCubeDimensions(cube)).thenReturn(List.of(time));
        Hierarchy hierarchy = hierarchy("Time", "[Time].[Time]");
        when(reader.getDimensionHierarchies(time)).thenReturn(List.of(hierarchy));
        Level year = level("Year", "[Time].[Time].[Year]", 1);
        when(year.getKeyColumnType()).thenReturn(Property.Datatype.TYPE_INTEGER);
        when(reader.getHierarchyLevels(hierarchy)).thenReturn(List.of(year));
        when(cube.getMeasures()).thenReturn(List.of());

        ModelColumn column = TabularModelBuilder.build(reader, cube).table("Time").orElseThrow().column("Year")
                .orElseThrow();

        assertThat(column.type()).isEqualTo(DaxType.INTEGER);
        assertThat(column.property()).contains("KEY0");
        assertThat(column.ofTheMember()).isTrue();
    }

    @Test
    void measuresAreTypedAsCsdlDeclaresThem() {
        assertThat(TabularModelBuilder.measureType(stored("sum", Optional.of(DataTypeJdbc.INTEGER))))
                .isEqualTo(DaxType.DECIMAL);
        assertThat(TabularModelBuilder.measureType(stored("count", Optional.empty()))).isEqualTo(DaxType.INTEGER);
        assertThat(TabularModelBuilder.measureType(stored("avg", Optional.of(DataTypeJdbc.INTEGER))))
                .isEqualTo(DaxType.DOUBLE);
        assertThat(TabularModelBuilder.measureType(stored("max", Optional.of(DataTypeJdbc.INTEGER))))
                .isEqualTo(DaxType.INTEGER);
        assertThat(TabularModelBuilder.measureType(measure("Calculated"))).isEqualTo(DaxType.DECIMAL);
    }

    private static StoredMeasure stored(String aggregator, Optional<DataTypeJdbc> dataType) {
        StoredMeasure measure = mock(StoredMeasure.class);
        when(measure.getAggregateFunction()).thenReturn(aggregator);
        when(measure.getDataType()).thenReturn(dataType);
        return measure;
    }

    @Test
    void sumsAndDifferencesOfStoredMeasuresAreNotBlankWhereOneOfThemIsNot() {
        Member a = storedMeasure("A");
        Member b = storedMeasure("B");
        Member c = storedMeasure("C");
        Member profit = calculated("Profit", infix("-", member(a), member(b)));
        Map<String, Member> cube = cube(a, b, c, profit);

        assertNotBlankWhereEach(decomposed(profit, cube), "[Measures].[A]", "[Measures].[B]");
        assertNotBlankWhereEach(decomposed(calculated("S", infix("-", infix("+", member(a), member(b)), member(c))),
                cube), "[Measures].[A]", "[Measures].[B]", "[Measures].[C]");
        assertNotBlankWhereEach(decomposed(calculated("Negated", call(new PrefixOperationAtom("-"),
                mock(FunctionDefinition.class), member(a))), cube), "[Measures].[A]");
        assertNotBlankWhereEach(decomposed(calculated("Parenthesized", call(new ParenthesesOperationAtom(),
                mock(ParenthesesFunction.class), infix("+", member(a), member(b)))), cube),
                "[Measures].[A]", "[Measures].[B]");
        // of another decomposed one
        assertNotBlankWhereEach(decomposed(calculated("Total", infix("+", member(profit), member(c))), cube),
                "[Measures].[A]", "[Measures].[B]", "[Measures].[C]");
        assertNotBlankWhereEach(decomposed(calculated("First", call(new FunctionOperationAtom("CoalesceEmpty"),
                mock(FunctionDefinition.class), member(a), member(b))), cube), "[Measures].[A]", "[Measures].[B]");
    }

    @Test
    void productsAndQuotientsAreBlankWhereOneOfThemIs() {
        Member a = storedMeasure("A");
        Member b = storedMeasure("B");
        Map<String, Member> cube = cube(a, b);

        for (String operator : new String[] { "/", "*" }) {
            MeasureDecomposition decomposition = decomposed(calculated("M", infix(operator, member(a), member(b))),
                    cube).orElseThrow();
            assertThat(decomposition.atoms()).containsExactlyInAnyOrder("[Measures].[A]", "[Measures].[B]");
            assertThat(decomposition.notBlankWhere("[Measures].[A]")).isFalse();
            assertThat(decomposition.support().holds(Set.of("[Measures].[A]", "[Measures].[B]"))).isTrue();
        }
    }

    @Test
    void otherMeasuresAreNotDecomposed() {
        Member a = storedMeasure("A");
        Member b = storedMeasure("B");
        Member c = storedMeasure("C");
        Map<String, Member> cube = cube(a, b, c);

        // of a constant or a condition
        Expression one = mock(Expression.class);
        assertThat(decomposed(calculated("Plus one", infix("+", member(a), one)), cube)).isEmpty();
        assertThat(decomposed(calculated("Conditional", call(new FunctionOperationAtom("IIf"),
                mock(FunctionDefinition.class), member(a), member(b), member(c))), cube)).isEmpty();
        // of a measure of another cube
        assertThat(decomposed(calculated("Foreign", infix("+", member(a), member(storedMeasure("Other")))), cube))
                .isEmpty();
        // of itself
        Member cyclic = measure("Cyclic");
        when(cyclic.isCalculated()).thenReturn(true);
        ResolvedFunCall itself = infix("+", member(a), member(cyclic));
        when(cyclic.getExpression()).thenReturn(itself);
        assertThat(decomposed(cyclic, cube(a, cyclic))).isEmpty();
    }

    @Test
    void measuresOfOtherMembersAreDecomposedWithTheirHierarchies() {
        Member sales = storedMeasure("Store Sales");
        Member cost = storedMeasure("Store Cost");
        Member profit = calculated("Profit", infix("-", member(sales), member(cost)));
        Hierarchy time = hierarchy("Time", "[Time].[Time]");
        Dimension timeDimension = dimension("Time", false);
        when(time.getDimension()).thenReturn(timeDimension);
        Expression previous = navigation("PrevMember", navigation("CurrentMember", current(time)));
        Member lastPeriod = calculated("Profit last Period", call(new FunctionOperationAtom("CoalesceEmpty"),
                mock(FunctionDefinition.class), tuple(member(profit), previous), member(profit)));
        Member growth = calculated("Profit Growth",
                infix("/", infix("-", member(profit), member(lastPeriod)), member(lastPeriod)));
        Map<String, Member> cube = cube(sales, cost, profit, lastPeriod, growth);

        // BLANK where Profit is, of the current and of the previous period
        MeasureDecomposition decomposition = decomposed(growth, cube).orElseThrow();
        assertNotBlankWhereEach(Optional.of(decomposition), "[Measures].[Store Sales]", "[Measures].[Store Cost]",
                "[Measures].[Store Sales] at [Time].[Time].PrevMember",
                "[Measures].[Store Cost] at [Time].[Time].PrevMember");
        assertThat(decomposition.shiftedHierarchies()).containsExactly("[Time].[Time]");
        assertThat(decomposed(calculated("Lagged", infix("+", member(profit), tuple(member(profit),
                call(new MethodOperationAtom("Lag"), mock(FunctionDefinition.class), current(time), number(2))))),
                cube).orElseThrow().atoms()).contains("[Measures].[Store Sales] at [Time].[Time].Lag(2)");
        // not BLANK where Profit of the previous period alone is not
        assertThat(decomposed(calculated("Share", infix("/", member(profit), tuple(member(profit), previous))), cube)
                .orElseThrow().notBlankWhere("[Measures].[Store Sales] at [Time].[Time].PrevMember")).isFalse();
        // of another expression of a member
        assertThat(decomposed(calculated("Other", infix("+", member(profit), tuple(member(profit),
                call(new FunctionOperationAtom("StrToMember"), mock(FunctionDefinition.class), current(time))))),
                cube)).isEmpty();
    }

    @Test
    void measuresOfTheDataMemberOfTheCurrentMemberAreOfItsOwnRows() {
        Member salary = storedMeasure("Org Salary");
        Hierarchy employees = hierarchy("Employees", "[Employees].[Employees]");
        Dimension dimension = dimension("Employees", false);
        when(employees.getDimension()).thenReturn(dimension);
        when(employees.hasAll()).thenReturn(true);
        Member employeeSalary = calculated("Employee Salary", tuple(
                navigation("DataMember", navigation("CurrentMember", current(employees))), member(salary)));

        // where Org Salary is BLANK so is it, not where it is not
        MeasureDecomposition decomposition = decomposed(employeeSalary, cube(salary, employeeSalary)).orElseThrow();
        assertThat(decomposition.atoms()).containsExactly("[Measures].[Org Salary]");
        assertThat(decomposition.notBlankWhere("[Measures].[Org Salary]")).isFalse();
        assertThat(decomposition.shiftedHierarchies()).isEmpty();
        assertThat(decomposition.currentHierarchies()).containsExactly("[Employees].[Employees]");
        // the data member of a member of a hierarchy without all member is of some rows
        when(employees.hasAll()).thenReturn(false);
        assertThat(decomposed(employeeSalary, cube(salary, employeeSalary))).isEmpty();
    }

    private static void assertNotBlankWhereEach(Optional<MeasureDecomposition> decomposition, String... atoms) {
        assertThat(decomposition).isPresent();
        assertThat(decomposition.get().atoms()).containsExactlyInAnyOrder(atoms);
        for (String atom : atoms) {
            assertThat(decomposition.get().notBlankWhere(atom)).as(atom).isTrue();
        }
    }

    private static Optional<MeasureDecomposition> decomposed(Member measure, Map<String, Member> cube) {
        return MeasureDecomposition.of(measure, cube);
    }

    private static Map<String, Member> cube(Member... measures) {
        Map<String, Member> cube = new HashMap<>();
        for (Member measure : measures) {
            cube.put(measure.getUniqueName(), measure);
        }
        return cube;
    }

    private static Member storedMeasure(String name) {
        Member member = measure(name);
        when(member.isMeasure()).thenReturn(true);
        return member;
    }

    private static Member calculated(String name, Expression expression) {
        Member member = storedMeasure(name);
        when(member.isCalculated()).thenReturn(true);
        when(member.getExpression()).thenReturn(expression);
        return member;
    }

    private static MemberExpression member(Member member) {
        when(member.isMeasure()).thenReturn(true);
        MemberExpression expression = mock(MemberExpression.class);
        when(expression.getMember()).thenReturn(member);
        return expression;
    }

    private static Expression current(Hierarchy hierarchy) {
        HierarchyExpression expression = mock(HierarchyExpression.class,
                withSettings().extraInterfaces(Expression.class));
        when(expression.getHierarchy()).thenReturn(hierarchy);
        return (Expression) expression;
    }

    private static Expression number(int value) {
        NumericLiteral literal = mock(NumericLiteral.class, withSettings().extraInterfaces(Expression.class));
        when(literal.getValue()).thenReturn(BigDecimal.valueOf(value));
        return (Expression) literal;
    }

    private static ResolvedFunCall navigation(String name, Expression of) {
        return call(new PlainPropertyOperationAtom(name), mock(FunctionDefinition.class), of);
    }

    private static ResolvedFunCall tuple(Expression... members) {
        return call(new ParenthesesOperationAtom(), mock(FunctionDefinition.class), members);
    }

    private static ResolvedFunCall infix(String operator, Expression left, Expression right) {
        return call(new InfixOperationAtom(operator), mock(FunctionDefinition.class), left, right);
    }

    private static ResolvedFunCall call(OperationAtom atom, FunctionDefinition function, Expression... args) {
        ResolvedFunCall call = mock(ResolvedFunCall.class);
        when(call.getOperationAtom()).thenReturn(atom);
        when(call.getFunDef()).thenReturn(function);
        when(call.getArgCount()).thenReturn(args.length);
        when(call.getArgs()).thenReturn(args);
        for (int i = 0; i < args.length; i++) {
            when(call.getArg(i)).thenReturn(args[i]);
        }
        return call;
    }

    @Test
    void aStoredMeasureWithoutAnAggregatorIsTypedByTheAggregatorItAnswers() {
        StoredMeasure measure = mock(StoredMeasure.class);
        Aggregator count = mock(
                Aggregator.class);
        when(count.getName()).thenReturn("count");
        when(measure.getPropertyValue("AGGREGATION_TYPE")).thenReturn(count);

        assertThat(TabularModelBuilder.measureType(measure)).isEqualTo(DaxType.INTEGER);
        assertThat(TabularModelBuilder.measureType(mock(StoredMeasure.class))).as("neither").isEqualTo(DaxType.DECIMAL);
    }
}
