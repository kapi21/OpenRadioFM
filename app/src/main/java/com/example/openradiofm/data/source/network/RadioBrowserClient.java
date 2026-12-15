package com.example.openradiofm.data.source.network;

import com.example.openradiofm.BuildConfig;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class RadioBrowserClient {
    // Los hosts at1, nl1 y fr1 no responden (comprobado dic-2026); all, de1, de2 y fi1 si.
    private static final String BASE_URL = "https://de1.api.radio-browser.info/";
    public static final String[] MIRRORS = {
            "https://de1.api.radio-browser.info/",
            "https://de2.api.radio-browser.info/",
            "https://fi1.api.radio-browser.info/",
            "https://all.api.radio-browser.info/"
    };

    private static final Map<String, RadioBrowserApi> apis = new HashMap<>();
    private static OkHttpClient httpClient;

    private static synchronized OkHttpClient getHttpClient() {
        if (httpClient == null) {
            httpClient = new OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .addInterceptor(new Interceptor() {
                        @Override
                        public Response intercept(Chain chain) throws IOException {
                            Request req = chain.request().newBuilder()
                                    .header("User-Agent", "OpenRadioFM/" + BuildConfig.VERSION_NAME)
                                    .build();
                            return chain.proceed(req);
                        }
                    })
                    .build();
        }
        return httpClient;
    }

    public static RadioBrowserApi getApi() {
        return getApi(BASE_URL);
    }

    public static synchronized RadioBrowserApi getApi(String baseUrl) {
        RadioBrowserApi api = apis.get(baseUrl);
        if (api == null) {
            Retrofit retrofit = new Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .client(getHttpClient())
                    .addConverterFactory(GsonConverterFactory.create())
                    .build();
            api = retrofit.create(RadioBrowserApi.class);
            apis.put(baseUrl, api);
        }
        return api;
    }
}
