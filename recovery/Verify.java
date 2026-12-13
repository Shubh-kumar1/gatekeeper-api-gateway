import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Filters;
import java.util.Arrays;

class Verify {
    public static void main(String[] ids) {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27019/?serverSelectionTimeoutMS=3000")) {
            var records = client.getDatabase("gatekeeper_analytics").getCollection("gateway_access_events");
            var query = Filters.and(Filters.in("_id", Arrays.asList(ids)),
                Filters.eq("routeId","catalog"), Filters.eq("status",200));
            System.out.println(records.countDocuments(query));
        }
    }
}
