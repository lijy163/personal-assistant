package com.personal.assistant.module.scheduler.job;

import com.fasterxml.jackson.databind.JsonNode;
import com.personal.assistant.module.reminder.service.WeatherDelivery;
import java.time.LocalDate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WeatherFallbackHandler implements JobHandler {
    private final WeatherDelivery delivery;
    private final RestClient client;
    private static final String URL = "https://api.open-meteo.com/v1/forecast?latitude=22.55&longitude=114.06"
            + "&timezone=Asia%2FShanghai&forecast_days=1&daily=weather_code,temperature_2m_min,temperature_2m_max,"
            + "precipitation_probability_max,wind_speed_10m_max&wind_speed_unit=ms&hourly=precipitation_probability";

    public WeatherFallbackHandler(WeatherDelivery delivery) {
        this.delivery = delivery;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(6000);
        factory.setReadTimeout(10000);
        client = RestClient.builder().requestFactory(factory).build();
    }
    public String type() { return "WEATHER_FALLBACK"; }
    public String execute(String config) { throw new IllegalStateException("需要任务所属用户"); }
    public String executeFor(Long uid, String config) {
        LocalDate day = LocalDate.now(WeatherDelivery.ZONE);
        String state = delivery.status(uid,day);
        if ("ACCEPTED".equals(state)) return "今日早报已受理，跳过";
        if (!"NONE".equals(state) && !"REJECTED".equals(state)) throw new IllegalStateException("需核对推送状态 " + state);
        var data = client.get().uri(java.net.URI.create(URL)).retrieve().body(JsonNode.class);
        return delivery.deliver(uid,day,"FALLBACK",format(data,day));
    }
    static String format(JsonNode root, LocalDate day) {
        JsonNode daily = root.path("daily");
        if (!day.toString().equals(daily.path("time").path(0).asText()))
            throw new IllegalStateException("天气源日期不符");
        double low = value(daily,"temperature_2m_min"), high = value(daily,"temperature_2m_max");
        int code = (int)value(daily,"weather_code");
        String sky = switch (code) {
            case 0 -> "晴"; case 1,2 -> "晴到多云"; case 3 -> "阴"; case 45,48 -> "有雾";
            case 51,53,55,56,57 -> "毛毛雨"; case 61,63,65,66,67 -> "有雨";
            case 80,81,82 -> "阵雨"; case 95,96,99 -> "雷暴";
            case 71,73,75,77,85,86 -> "有雪"; default -> "天气现象待核实";
        };
        var rain = daily.path("precipitation_probability_max").path(0);
        var wind = daily.path("wind_speed_10m_max").path(0);
        var hourly = root.path("hourly").path("precipitation_probability");
        int peak = -1, hour = -1;
        for (int i=0; i<24; i++) {
            if (hourly.path(i).isNumber() && hourly.path(i).asInt()>peak) {
                peak=hourly.path(i).asInt(); hour=i;
            }
        }
        String clothes = low<10 ? "厚外套，注意保暖" : low<18 ? "长袖搭配外套" : low<23 ? "备薄外套" : "轻薄透气衣物";
        String umbrella = code>=51 || !rain.isNumber() || rain.asInt()>=30 ? "建议带伞" : "出门前留意临近降雨";
        return "🌡️ **气温** " + low + "～" + high + "℃\n\n🌤️ **天气** " + sky
                + "\n\n🌧️ **最高降雨概率** " + (rain.isNumber() ? rain.asInt()+"%" : "暂无数据")
                + (peak>=30 ? "，" + hour + " 时附近较高" : "")
                + (wind.isNumber() ? "\n\n💨 **最大风速** " + wind.asText()+" m/s" : "")
                + "\n\n👕 **穿衣** " + clothes + "\n\n☂️ **出行** " + umbrella
                + "\n\n本简报未核验实时预警，请查看[深圳市气象局](https://weather.sz.gov.cn/)。"
                + "\n\n数据来源 [Open-Meteo](https://open-meteo.com/) · 服务器备用预报";
    }
    private static double value(JsonNode daily,String field) {
        var number = daily.path(field).path(0);
        if (!number.isNumber()) throw new IllegalStateException("天气源缺少 " + field);
        return number.asDouble();
    }
}
