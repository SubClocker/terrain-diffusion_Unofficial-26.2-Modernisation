    // Terrain Diffusion: the vertices of the surf's mesh (SurfVertices), inside gbuffers_water's main()
    td_surf0 = vec4(0.0);
    td_surf1 = vec4(0.0);
    td_surf_normal = vec3(0.0, 1.0, 0.0);
    td_surf_drift = vec2(0.0);
    td_surf_bed = vec3(0.44, 0.42, 0.30);
    td_surf_thrown = 0.0;
    // (blocks have 1 or -1 there; mc_Entity will not do, it reaches this program only by some drivers' luck)
    if (at_tangent.w > 0.4 && at_tangent.w < 0.6) {
        material_mask = uint(MATERIAL_WATER);
        bool td_spray = gl_Color.a > 0.85;
        bool td_sand = gl_Color.a > 0.52 && gl_Color.a < 0.60;
        float td_thick = 12.0 * gl_Color.b * gl_Color.b;
        td_surf0 = vec4(gl_Color.r, td_sand ? 0.0 : gl_Color.g, td_spray ? 0.1 : td_thick, td_spray ? 0.0 : td_sand ? 0.25 : gl_Color.a);
        td_surf1 = vec4(gl_MultiTexCoord0.xy, td_spray ? 1.0 + td_thick : 1.0, td_spray ? 1.0 : td_sand ? -1.0 - gl_Color.g : 0.0);
        vec2 td_o = gl_MultiTexCoord1.xy * (1.0 / 32000.0);
        td_surf_normal = vec3(td_o.x, 1.0 - abs(td_o.x) - abs(td_o.y), td_o.y);
        if (td_surf_normal.y < 0.0) {
            td_surf_normal.xz = (1.0 - abs(td_o.yx)) * vec2(td_o.x >= 0.0 ? 1.0 : -1.0, td_o.y >= 0.0 ? 1.0 : -1.0);
        }
        td_surf_normal = normalize(td_surf_normal);
        // (the sprite's middle after the point; before it how far the waves have carried the water, 1/64 block)
        uv = fract(mc_midTexCoord);
        td_surf_drift = floor(mc_midTexCoord) * (1.0 / 64.0);
        light_levels = vec2(0.0, 1.0);
        tint = vec4(at_midBlock.xyz * (1.0 / 127.0), 1.0);
        // (the ground's colour: how light it is and of which kind, SurfMesh.bed)
        // (below 0: a thrown lip's)
        float td_ground = at_midBlock.w;
        if (td_ground < -0.5) {
            td_surf_thrown = 1.0;
            td_ground = -td_ground;
        }
        if (td_ground > 1.5) {
            float td_kind = floor((td_ground + 0.5) / 32.0), td_light = (floor(td_ground + 0.5) - 32.0 * td_kind) / 31.0;
            td_surf_bed = 0.5 * td_light * td_light * (td_kind < 0.5 ? vec3(1.0) : td_kind < 1.5 ? vec3(1.05, 1.0, 0.71) : td_kind < 2.5 ? vec3(1.45, 0.92, 0.55) : vec3(0.82, 1.05, 0.95));
        }
    }
