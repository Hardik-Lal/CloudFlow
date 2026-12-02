package com.cloudflow.edge.service;

import java.util.List;

/** A module that publishes routes to the edge router (environments, previews). */
public interface EdgeRouteContributor {

  List<EdgeRoute> routes();
}
