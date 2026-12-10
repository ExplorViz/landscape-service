package net.explorviz.landscape.messaging.telemetry.handler;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import java.util.Map;
import net.explorviz.landscape.util.otel.SpanFactory;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;

/**
 * Outcome of a query that writes a telemetry entity to the graph.
 *
 * @param found Whether the query returned the node it was meant to find or create
 * @param changed Whether the query created, deleted or modified anything in the graph
 */
record TelemetryWrite(boolean found, boolean changed) {

  /**
   * Runs the query within a span.
   *
   * <p>The database counts every {@code SET} of a property as an update, also if the property had
   * that value before. For {@link #changed} to tell whether the graph is different afterwards, a
   * query must therefore only set the properties whose value differs.
   */
  static TelemetryWrite run(
      final Session session,
      final Tracer tracer,
      final String spanName,
      final String query,
      final Map<String, ?> params) {
    final Span span = SpanFactory.startNeo4jSpan(tracer, spanName, query, params);
    try {
      final Result result = session.query(query, params);
      final boolean found = result.iterator().hasNext();
      return new TelemetryWrite(found, result.queryStatistics().containsUpdates());
    } finally {
      span.end();
    }
  }
}
