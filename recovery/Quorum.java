import java.util.*;
import java.time.Duration;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.*;

class Quorum {
    public static void main(String[] args) throws Exception {
        String name = "recovery";
        var p = new Properties();
        p.put("bootstrap.servers","127.0.0.1:19701,127.0.0.1:19702,127.0.0.1:19703");
        p.put("acks","all");
        p.put("auto.offset.reset","earliest");
        p.put("enable.auto.commit","false");
        try (var admin = Admin.create(p);
             var producer = new KafkaProducer<>(p,new StringSerializer(),new StringSerializer());
             var reader = new KafkaConsumer<>(p,new StringDeserializer(),new StringDeserializer())) {
            var topic = new NewTopic(name,1,(short)3).configs(Map.of("min.insync.replicas","2"));
            admin.createTopics(List.of(topic)).all().get();
            var tp = new TopicPartition(name,0);
            for (int i=0; i<90; i++) {
                var part = admin.describeTopics(List.of(name)).allTopicNames().get().get(name).partitions().getFirst();
                if (part.isr().size()==3) break;
                if (i==89) throw new IllegalStateException("Missing replica");
                Thread.sleep(500);
            }
            producer.send(new ProducerRecord<>(name,"before")).get();
            var part = admin.describeTopics(List.of(name)).allTopicNames().get().get(name).partitions().getFirst();
            System.out.println(part.leader().id());
            if (!"stopped".equals(System.console()==null ? new Scanner(System.in).nextLine() : System.console().readLine()))
                throw new IllegalStateException();
            producer.send(new ProducerRecord<>(name,"after")).get();
            reader.assign(List.of(tp));
            reader.seek(tp,0);
            var values=new ArrayList<String>();
            for(int i=0;i<30 && values.size()<2;i++)
                for(var record:reader.poll(Duration.ofSeconds(1))) values.add(record.value());
            if(!values.equals(List.of("before","after"))) throw new IllegalStateException(values.toString());
            System.out.println("Kafka RF3 / min ISR 2: both records verified");
        }
    }
}
