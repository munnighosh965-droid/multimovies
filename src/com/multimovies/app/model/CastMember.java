package com.multimovies.app.model;

import java.io.Serializable;

/** Cast member shown on title detail screens. */
public class CastMember implements Serializable {
    public String name;
    public String role;
    public String photoUrl;
    public String url;

    public CastMember(String name, String role, String photoUrl, String url) {
        this.name = name != null ? name : "";
        this.role = role != null ? role : "";
        this.photoUrl = photoUrl != null ? photoUrl : "";
        this.url = url != null ? url : "";
    }
}
