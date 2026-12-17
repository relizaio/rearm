/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import io.reliza.exceptions.IdentifierValueRefusedException;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;

/**
 * An identifier of a constrained type (SPECIFICATION, COMPLIANCE_DOCUMENT) whose value is outside its closed list
 * is refused at the API boundary, naming the value's path (task TPF-310, architecture 3.4).
 *
 * <p>Keyed on the input type, not on a mutation: before the data fetcher of a field runs, every coerced argument
 * whose declared type can reach {@code IdentifierInput} is walked by its declared type, and the first
 * {@code IdentifierInput} whose {@code idType} is constrained and whose {@code idValue} is not allowed
 * ({@link RearmIdentifier#valueAllowed}) throws {@link IdentifierValueRefusedException}, which
 * {@code GraphQLExceptionHandlers.handleIdentifierValueRefused} answers as BAD_REQUEST. Both endpoints
 * ({@code /graphql} and {@code /api/programmatic/graphql}) run this one engine. Nothing of the refused field runs:
 * not its authorization, a read, an upload or a write. A field none of whose arguments can carry an identifier is
 * not wrapped; the decision is made from the schema alone.
 *
 * <p>Stored data is never checked here: a save of a stored list made by the server, and a request that does not
 * send the list, leave a stored value as it is.
 */
@Component
public class IdentifierVocabularyInstrumentation extends SimplePerformantInstrumentation {

	static final String IDENTIFIER_INPUT = "IdentifierInput";

	private static final String ID_TYPE = "idType";
	private static final String ID_VALUE = "idValue";

	private static final Map<String, RearmIdentifierType> TYPES_BY_NAME = Arrays.stream(RearmIdentifierType.values())
			.collect(Collectors.toUnmodifiableMap(RearmIdentifierType::name, Function.identity()));

	/** The carrier set of the last schema seen; another schema instance recomputes it. */
	private record Carriers(GraphQLSchema schema, Set<String> names) {}

	private volatile Carriers lastCarriers;

	@Override
	public DataFetcher<?> instrumentDataFetcher(DataFetcher<?> dataFetcher, InstrumentationFieldFetchParameters parameters,
			InstrumentationState state) {
		GraphQLFieldDefinition field = parameters.getEnvironment().getFieldDefinition();
		if (field.getArguments().isEmpty()) return dataFetcher;
		Set<String> carriers = carriersOf(parameters.getEnvironment().getGraphQLSchema());
		if (!carriesIdentifiers(field, carriers)) return dataFetcher;
		return env -> {
			refuse(field, env.getArguments(), carriers);
			return dataFetcher.get(env);
		};
	}

	/** Whether any declared argument of the field has a type, wrappers taken off, in {@code carriers}. */
	static boolean carriesIdentifiers(GraphQLFieldDefinition field, Set<String> carriers) {
		for (GraphQLArgument a : field.getArguments()) {
			if (carriers.contains(nameOf(a.getType()))) return true;
		}
		return false;
	}

	private Set<String> carriersOf(GraphQLSchema schema) {
		Carriers c = lastCarriers;
		if (null != c && c.schema() == schema) return c.names();
		Set<String> names = carriers(schema);
		lastCarriers = new Carriers(schema, names);
		return names;
	}

	/**
	 * The names of the input object types from which IdentifierInput is reachable, itself included: a fixpoint over
	 * the schema's input object types (input types may refer to each other in a cycle). Empty when the schema has no
	 * IdentifierInput.
	 */
	static Set<String> carriers(GraphQLSchema schema) {
		Set<String> names = new HashSet<>();
		if (!(schema.getType(IDENTIFIER_INPUT) instanceof GraphQLInputObjectType)) return Set.of();
		names.add(IDENTIFIER_INPUT);
		List<GraphQLInputObjectType> inputs = schema.getAllTypesAsList().stream()
				.filter(GraphQLInputObjectType.class::isInstance).map(GraphQLInputObjectType.class::cast).toList();
		boolean added = true;
		while (added) {
			added = false;
			for (GraphQLInputObjectType t : inputs) {
				if (names.contains(t.getName())) continue;
				for (GraphQLInputObjectField f : t.getFields()) {
					if (names.contains(nameOf(f.getType()))) {
						names.add(t.getName());
						added = true;
						break;
					}
				}
			}
		}
		return Set.copyOf(names);
	}

	private static String nameOf(GraphQLType type) {
		return GraphQLTypeUtil.unwrapAll(type) instanceof GraphQLNamedType n ? n.getName() : null;
	}

	/**
	 * Throws IdentifierValueRefusedException for the first identifier, in the order of the field's declared arguments
	 * and of the lists, whose value is not allowed for its type.
	 */
	static void refuse(GraphQLFieldDefinition field, Map<String, Object> arguments, Set<String> carriers) {
		if (null == arguments) return;
		Path path = new Path();
		for (GraphQLArgument a : field.getArguments()) {
			if (!arguments.containsKey(a.getName())) continue;
			path.push(a.getName());
			walk(a.getType(), arguments.get(a.getName()), path, carriers);
			path.pop();
		}
	}

	/**
	 * Follows the value by its declared type, never by its shape: null is nothing; a list type takes each element of
	 * a Collection under {@code path[i]}, and a value that is not a Collection as the single element; an input
	 * object type in {@code carriers} with a Map value is checked (IdentifierInput) or walked field by declared
	 * field; anything else (a scalar, an enum, an input object that cannot carry an identifier, a value of an
	 * unexpected Java type) is skipped without looking at it.
	 */
	private static void walk(GraphQLInputType type, Object value, Path path, Set<String> carriers) {
		if (null == value) return;
		if (type instanceof GraphQLNonNull nn) {
			walk((GraphQLInputType) nn.getWrappedType(), value, path, carriers);
		} else if (type instanceof GraphQLList list) {
			GraphQLInputType element = (GraphQLInputType) list.getWrappedType();
			if (value instanceof Collection<?> c) {
				int i = 0;
				for (Object e : c) {
					path.push(i);
					walk(element, e, path, carriers);
					path.pop();
					i++;
				}
			} else {
				walk(element, value, path, carriers); // a single value standing for a list
			}
		} else if (type instanceof GraphQLInputObjectType object && carriers.contains(object.getName())
				&& value instanceof Map<?, ?> map) {
			if (IDENTIFIER_INPUT.equals(object.getName())) {
				check(map, path);
				return;
			}
			for (GraphQLInputObjectField f : object.getFields()) {
				if (!map.containsKey(f.getName())) continue;
				path.push(f.getName());
				walk(f.getType(), map.get(f.getName()), path, carriers);
				path.pop();
			}
		}
	}

	/** One identifier: a constrained type needs an allowed value; an unreadable type is not checked. */
	private static void check(Map<?, ?> identifier, Path path) {
		RearmIdentifierType type = typeOf(identifier.get(ID_TYPE));
		if (null == type || !RearmIdentifier.constrains(type)) return;
		String value = identifier.get(ID_VALUE) instanceof String s ? s : null;
		if (!RearmIdentifier.valueAllowed(type, value)) {
			throw new IdentifierValueRefusedException(path.render() + "." + ID_VALUE, type, value);
		}
	}

	/** The coerced enum, handed over as the Java constant or as its name; null for anything else. */
	private static RearmIdentifierType typeOf(Object idType) {
		if (idType instanceof RearmIdentifierType t) return t;
		if (idType instanceof Enum<?> e) return TYPES_BY_NAME.get(e.name());
		if (idType instanceof String s) return TYPES_BY_NAME.get(s);
		return null;
	}

	/** Argument and field names and list indexes, rendered only on a refusal. */
	private static final class Path {
		private final ArrayDeque<Object> segments = new ArrayDeque<>();

		void push(Object segment) {
			segments.addLast(segment);
		}

		void pop() {
			segments.removeLast();
		}

		String render() {
			StringBuilder b = new StringBuilder();
			for (Object segment : segments) {
				if (segment instanceof Integer i) b.append('[').append((int) i).append(']');
				else if (b.isEmpty()) b.append(segment);
				else b.append('.').append(segment);
			}
			return b.toString();
		}
	}
}
