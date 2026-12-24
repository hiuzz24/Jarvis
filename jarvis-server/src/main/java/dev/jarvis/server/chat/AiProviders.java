package dev.jarvis.server.chat;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
@Component
@EnableConfigurationProperties({AiSettings.class,DeepSeekSettings.class})
class AiProviders {
 private final DeepSeekCloudProvider deepseek;
 AiProviders(DeepSeekCloudProvider deepseek){this.deepseek=deepseek;}
 AiProvider.Status select(String provider,String model){
  if(provider!=null&&!provider.equals("deepseek")||model!=null&&!model.equals(DeepSeekCloudProvider.MODEL))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This provider/model has been retired. Select DeepSeek V4.1 Flash.");
  return deepseek.status(DeepSeekCloudProvider.MODEL);
 }
 Catalog catalog(){return new Catalog("deepseek",DeepSeekCloudProvider.MODEL,List.of(deepseek.status(DeepSeekCloudProvider.MODEL)));}
 record Catalog(String defaultProvider,String defaultModel,List<AiProvider.Status> providers){}
}
