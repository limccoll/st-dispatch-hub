package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.paginators.QueryIterable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DynamoDB repository with a mocked {@link DynamoDbClient}: checks the attribute types (S / N),
 * that lookups are GetItem / Query on the right index, and that Scan is never used.
 */
@ExtendWith(MockitoExtension.class)
class DynamoShipmentRepositoryTest {

    @Mock
    DynamoDbClient dynamo;

    private static final ShipmentItem ITEM = new ShipmentItem("ref-1", "man-1", "car-1",
            LocalDate.parse("2026-11-20"), Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2,
            new BigDecimal("16.99"), "manifests/car-1/ref-1.json");

    private DynamoShipmentRepository repo() {
        return new DynamoShipmentRepository(dynamo, new DispatchProperties(
                null, new DispatchProperties.Shipments("test-table"), null));
    }

    // the item as stored in dynamo (spec 4.2)
    private static Map<String, AttributeValue> storedItem(String ref, String date, String total) {
        return Map.of(
                "shipmentRef", AttributeValue.fromS(ref),
                "manifestNo", AttributeValue.fromS("man-1"),
                "carrierId", AttributeValue.fromS("car-1"),
                "dispatchDate", AttributeValue.fromS(date),
                "registeredAt", AttributeValue.fromS("2026-11-20T09:15:00Z"),
                "state", AttributeValue.fromS("REGISTERED"),
                "parcelCount", AttributeValue.fromN("2"),
                "totalCharge", AttributeValue.fromN(total),
                "manifestKey", AttributeValue.fromS("manifests/car-1/" + ref + ".json"));
    }

    @AfterEach
    void neverScans() {
        verify(dynamo, never()).scan(any(ScanRequest.class));
    }

    @Test
    void putWritesStringsAndNumbersWithTheRightTypes() {
        repo().put(ITEM);

        ArgumentCaptor<PutItemRequest> req = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo).putItem(req.capture());
        assertThat(req.getValue().tableName()).isEqualTo("test-table");
        assertThat(req.getValue().item()).isEqualTo(storedItem("ref-1", "2026-11-20", "16.99"));
        // create-only, never overwrite (week 8)
        assertThat(req.getValue().conditionExpression()).isEqualTo("attribute_not_exists(shipmentRef)");
    }

    @Test
    void totalChargeIsWrittenAsPlainStringNotScientific() {
        repo().put(new ShipmentItem("ref-2", "m", "c", LocalDate.parse("2026-11-20"), Instant.EPOCH,
                ShipmentState.REGISTERED, 1, new BigDecimal("1.20E+3"), "k"));
        ArgumentCaptor<PutItemRequest> req = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo).putItem(req.capture());
        assertThat(req.getValue().item().get("totalCharge").n()).isEqualTo("1200");
    }

    @Test
    void getIsAConsistentGetItemAndMapsBack() {
        when(dynamo.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(storedItem("ref-1", "2026-11-20", "16.99")).build());

        assertThat(repo().get("ref-1")).contains(ITEM);

        ArgumentCaptor<GetItemRequest> req = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(dynamo).getItem(req.capture());
        assertThat(req.getValue().key()).isEqualTo(Map.of("shipmentRef", AttributeValue.fromS("ref-1")));
        assertThat(req.getValue().consistentRead()).isTrue();
    }

    @Test
    void getPutsBackTheTwoDecimalsDynamoDrops() {
        // dynamo stores 100.00 as 100
        when(dynamo.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(storedItem("ref-1", "2026-11-20", "100")).build());
        assertThat(repo().get("ref-1").orElseThrow().totalCharge().toPlainString()).isEqualTo("100.00");
    }

    @Test
    void getUnknownIsEmpty() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());
        assertThat(repo().get("nope")).isEmpty();
    }

    @Test
    void manifestExistsQueriesTheManifestIndex() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(1).build());

        assertThat(repo().manifestExists("man-1")).isTrue();

        ArgumentCaptor<QueryRequest> req = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).query(req.capture());
        assertThat(req.getValue().indexName()).isEqualTo("manifest-index");
        assertThat(req.getValue().keyConditionExpression()).isEqualTo("manifestNo = :m");
        assertThat(req.getValue().expressionAttributeValues()).containsEntry(":m", AttributeValue.fromS("man-1"));
    }

    @Test
    void manifestNotThereIsFalse() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(0).build());
        assertThat(repo().manifestExists("new")).isFalse();
    }

    @Test
    void listByCarrierQueriesTheCarrierIndexAscendingAndFollowsEveryPage() {
        // mockito would return null here, so build the real paginator by hand
        // -> it really calls the mocked query() for both pages
        when(dynamo.queryPaginator(any(QueryRequest.class)))
                .thenAnswer(inv -> new QueryIterable(dynamo, inv.getArgument(0)));
        // two pages, the first says theres more
        when(dynamo.query(any(QueryRequest.class))).thenReturn(
                QueryResponse.builder().items(storedItem("ref-old", "2026-11-01", "1.00"))
                        .lastEvaluatedKey(Map.of("shipmentRef", AttributeValue.fromS("ref-old"))).build(),
                QueryResponse.builder().items(storedItem("ref-new", "2026-11-20", "2.00")).build());

        List<ShipmentItem> result = repo().listByCarrier("car-1");

        assertThat(result).extracting(ShipmentItem::shipmentRef).containsExactly("ref-old", "ref-new");
        ArgumentCaptor<QueryRequest> req = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).queryPaginator(req.capture());
        assertThat(req.getValue().indexName()).isEqualTo("carrier-dispatch-index");
        assertThat(req.getValue().keyConditionExpression()).isEqualTo("carrierId = :c");
        assertThat(req.getValue().scanIndexForward()).isTrue(); // oldest dispatchDate first
    }

    @Test
    void removeDeletesByPartitionKey() {
        repo().remove("ref-1");
        ArgumentCaptor<DeleteItemRequest> req = ArgumentCaptor.forClass(DeleteItemRequest.class);
        verify(dynamo).deleteItem(req.capture());
        assertThat(req.getValue().tableName()).isEqualTo("test-table");
        assertThat(req.getValue().key()).isEqualTo(Map.of("shipmentRef", AttributeValue.fromS("ref-1")));
    }
}
