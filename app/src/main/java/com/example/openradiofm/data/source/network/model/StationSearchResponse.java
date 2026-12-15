package com.example.openradiofm.data.source.network.model;

import com.google.gson.annotations.SerializedName;

public class StationSearchResponse {
    @SerializedName("name")
    private String name;

    @SerializedName("favicon")
    private String favicon;

    @SerializedName("url")
    private String streamUrl;

    @SerializedName("url_resolved")
    private String urlResolved;

    @SerializedName("tags")
    private String tags;

    @SerializedName("country")
    private String country;

    @SerializedName("countrycode")
    private String countryCode;

    @SerializedName("state")
    private String state;

    @SerializedName("codec")
    private String codec;

    @SerializedName("bitrate")
    private int bitrate;

    @SerializedName("stationuuid")
    private String stationuuid;

    public String getName() {
        return name;
    }

    public String getFavicon() {
        return favicon;
    }

    public String getTags() {
        return tags;
    }

    public String getStreamUrl() {
        return streamUrl;
    }

    public String getUrlResolved() {
        return urlResolved;
    }

    public String getCountry() {
        return country;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public String getState() {
        return state;
    }

    public String getCodec() {
        return codec;
    }

    public int getBitrate() {
        return bitrate;
    }

    public String getStationuuid() {
        return stationuuid;
    }

    /** URL de stream preferida: la resuelta si existe, si no la original. */
    public String getBestStreamUrl() {
        if (urlResolved != null && !urlResolved.trim().isEmpty()) {
            return urlResolved.trim();
        }
        return streamUrl;
    }
}
