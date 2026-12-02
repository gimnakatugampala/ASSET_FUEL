package lk.assetengineering.fuel_comsumption_tracker;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SharedLedgerTest {
    @Test
    public void sendsAndReceivesOverTheEmulatorNetwork() throws Exception {
        String server = InstrumentationRegistry.getArguments().getString("fuelServer");
        String token = InstrumentationRegistry.getArguments().getString("fuelToken");
        Assume.assumeTrue(server != null && token != null);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String sourceName = "network-source-" + FuelStore.publicId();
        String targetName = "network-target-" + FuelStore.publicId();
        try (FuelStore source = new FuelStore(context, sourceName);
             FuelStore target = new FuelStore(context, targetName)) {
            long storage = source.setOpeningStock("Network Test Site", "Diesel", 200_000);
            source.addAsset("Network Test Asset", "Company owned");
            source.record(storage, true, 40_000, source.assets().get(0).id, "GIN-TEST", "");

            SyncLedger sender = new SyncLedger(source);
            JSONObject upload = sender.batch();
            JSONObject ack = exchange(server, token, upload);
            sender.apply(ack);
            assertEquals(3, ack.getJSONArray("accepted").length());
            assertEquals(0, sender.batch().getJSONArray("events").length());
            assertEquals(3, exchange(server, token, upload).getJSONArray("accepted").length());

            SyncLedger receiver = new SyncLedger(target);
            receiver.apply(exchange(server, token, receiver.batch()));
            assertEquals(160_000, target.balance(target.storages().get(0).id));
            assertEquals(40_000, target.issuedTo(target.assets().get(0).id));
            assertEquals(2, target.history(null, 10).size());
        } finally {
            context.deleteDatabase(sourceName);
            context.deleteDatabase(targetName);
        }
    }

    private JSONObject exchange(String server, String token, JSONObject request) throws Exception {
        return FuelSync.request(server + "/api/sync", token, "application/json",
                request.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void importsSharedEventsAndKeepsConflictingReceiptOutOfTotals() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String sourceName = "test-source-" + FuelStore.publicId();
        String targetName = "test-target-" + FuelStore.publicId();
        try (FuelStore source = new FuelStore(context, sourceName);
             FuelStore target = new FuelStore(context, targetName)) {
            long north = source.setOpeningStock("North", "Diesel", 200_000);
            source.addAsset("Tipper 1", "Rented");
            long asset = source.assets().get(0).id;
            source.record(north, true, 40_000, asset, "GIN-1", "");
            source.recordOutside(asset, "Station A", "R1", 48_000, 50_000L, null);
            source.recordCheck(north, 155_000, "Measured");

            long localNorth = target.setOpeningStock("North", "Diesel", 190_000);
            target.addAsset("Tipper 1", "Rented");
            long localAsset = target.assets().get(0).id;
            target.recordOutside(localAsset, "Station A", "r1", 49_000, null, null);

            SyncLedger producer = new SyncLedger(source);
            JSONArray events = producer.batch().getJSONArray("events");
            JSONArray accepted = new JSONArray();
            for (int i = 0; i < events.length(); i++) {
                JSONObject event = events.getJSONObject(i);
                accepted.put(event.getString("id"));
                if (FuelStore.ISSUE.equals(event.getString("kind"))) event.put("erp", "GIN-42");
            }
            SyncLedger consumer = new SyncLedger(target);
            JSONObject response = new JSONObject().put("accepted", new JSONArray())
                    .put("rejected", new JSONArray()).put("events", events)
                    .put("cursor", 5).put("ledger", "test-ledger");
            consumer.apply(response);
            consumer.apply(response);

            assertEquals(160_000, target.balance(localNorth));
            assertEquals(88_000, target.issuedTo(localAsset));
            assertEquals(2, consumer.conflictCount());
            assertEquals(1, target.checks(localNorth).size());
            assertEquals(155_000, target.checks(localNorth).get(0).counted);
            assertTrue(target.history(localAsset, 10).stream().anyMatch(row -> "GIN-42".equals(row.erpReference)));
            assertEquals(0, consumer.batch().getJSONArray("events").length());

            response.put("accepted", accepted);
            producer.apply(response);
            assertEquals(0, producer.batch().getJSONArray("events").length());
            assertEquals(160_000, source.balance(north));
        } finally {
            context.deleteDatabase(sourceName);
            context.deleteDatabase(targetName);
        }
    }
}
