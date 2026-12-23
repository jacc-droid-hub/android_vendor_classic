#pragma version(1)

#pragma rs java_package_name(com.android.phasebeam)

#include "rs_graphics.rsh"

// Android 10's RenderScript compiler drops #pragma stateStore(parent), so the
// script runs with the default (no blending) state unless it binds its own
rs_program_store gPS;
rs_program_raster gPR;

rs_allocation textureDot;
rs_allocation textureBeam;

rs_program_vertex vertBg;
rs_program_fragment fragBg;

rs_program_vertex vertDots;
rs_program_fragment fragDots;

static int numBeamParticles;
static int numDotParticles;
static int numVertColors;

typedef struct __attribute__((packed, aligned(4))) Particle {
    float3 position;
    float offsetX;
    float3 adjust;
} Particle_t;

typedef struct VpConsts {
    rs_matrix4x4 MVP;
    float scaleSize;
} VpConsts_t;
VpConsts_t *vpConstants;

typedef struct VertexColor_s {
    float3 position;
    float offsetX;
    float4 color;
    float4 realColor;
    float3 adjust;
} VertexColor;

VertexColor* vertexColors;
Particle_t *dotParticles;
Particle_t *beamParticles;
rs_mesh dotMesh;
rs_mesh beamMesh;
rs_mesh gBackgroundMesh;

float3 adjust = { -1.0, 1.0, 1.0 };
float3 oldAdjust = { -1.0, 1.0, 1.0 };
float densityDPI;
float xOffset = 0.5;

static float screenWidth;
static float screenHeight;
static float halfScreenWidth;
static float quarterScreenWidth;
static float quarterScreenHeight;
static float halfScreenHeight;

static float newOffset = 0.5;
static float oldOffset = 0.5;

static const float zxParticleSpeed = 0.0000780;
static const float zxBeamSpeed = 0.00005;
static float yzParticleSpeed = 0.00011;
static float yzBeamSpeed = 0.000080;

// The look was made for a 16:9 phone of 480 x 853 dp, with 28 dots and 28 beams. Dots and
// beams are placed in screen units, so on bigger screens there are more of them, and they
// rise at the same physical speed, instead of spreading out and speeding up.
#define DESIGN_DOTS 28

// The dots' x range. dot_vs.glsl shifts a dot left by offsetX * z * 0.07 for parallax
// (offsetX is 0 to 2 as the home screen scrolls), so a dot can be on screen anywhere from
// x = -1 to x = 1 + z * 0.14. The original respawned dots at 0 to 3 and only wrapped them
// back at x = z / 2 (up to 12.5), so most of them sat far off screen to the right, and at
// a scroll offset of 0 (the wallpaper picker, the first home screen page) almost none showed.
#define DOT_MARGIN 0.2f
static float dotMinX(float z) {
    return -1.0f - DOT_MARGIN;
}
static float dotMaxX(float z) {
    return 1.0f + z * 0.14f + DOT_MARGIN;
}
#define DESIGN_W_DP 480.0f
#define DESIGN_H_DP 853.3f

void positionParticles() {
    screenWidth = rsgGetWidth();
    screenHeight = rsgGetHeight();
    halfScreenWidth = screenWidth/2.0f;
    halfScreenHeight = screenHeight/2.0f;
    quarterScreenWidth = screenWidth/4.0f;
    quarterScreenHeight = screenHeight/4.0f;
    float dp = densityDPI > 0 ? 160.0f / densityDPI : 1.0f;
    float wDp = screenWidth * dp;
    float hDp = screenHeight * dp;
    int shown = (int)(DESIGN_DOTS * (wDp * hDp) / (DESIGN_W_DP * DESIGN_H_DP) + 0.5f);
    if (shown < DESIGN_DOTS) shown = DESIGN_DOTS;
    yzParticleSpeed = 0.00011f * DESIGN_H_DP / hDp;
    yzBeamSpeed = 0.000080f * DESIGN_H_DP / hDp;

    Particle_t* particle = dotParticles;
    int dotRoom = rsAllocationGetDimX(rsGetAllocation(dotParticles));
    // The ones not shown wait far off screen; root() only moves the shown ones
    numDotParticles = min(shown, dotRoom);
    for (int i = numDotParticles; i < dotRoom; i++) {
        dotParticles[i].position.x = 100.0f;
        dotParticles[i].position.y = 100.0f;
        dotParticles[i].position.z = 1.0f;
    }
    numVertColors = rsAllocationGetDimX(rsGetAllocation(vertexColors));
    for(int i=0; i<numDotParticles; i++) {
        particle->position.y = rsRand(-1.25f, 1.25f);

        float z;
        if (i < 3) {
            z = 14.0f;
        } else if(i < 7) {
            z = 25.0f;
        } else if(i < 4) {
            z = rsRand(10.f, 20.f);
        } else if(i == 10) {
            z = 24.0f;
            particle->position.x = 1.0;
        } else {
            z = rsRand(6.0f, 14.0f);
        }
        particle->position.z = z;
        if (i != 10) {
            particle->position.x = rsRand(dotMinX(z), dotMaxX(z));
        }
        particle->offsetX = 0;
        particle->adjust = adjust;

        particle++;
    }

    int beamRoom = rsAllocationGetDimX(rsGetAllocation(beamParticles));
    numBeamParticles = min(shown, beamRoom);
    for (int i = numBeamParticles; i < beamRoom; i++) {
        beamParticles[i].position.x = 100.0f;
        beamParticles[i].position.y = 100.0f;
        beamParticles[i].position.z = 1.0f;
    }
    // A pointer of its own: stepping beamParticles itself left it past the end, so root()
    // moved the memory after the beams instead of the beams
    Particle_t* beam = beamParticles;
    for(int i=0; i<numBeamParticles; i++) {
        float z;
        if(i < 20) {
            z = rsRand(4.0f, 10.0f)/2.0f;
        } else {
            z = rsRand(4.0f, 35.0f)/2.0f;
        }
        beam->position.x = rsRand(-1.25f, 1.25f);
        beam->position.y = rsRand(-1.05f, 1.205f);

        beam->position.z = z;
        beam->offsetX = 0;
        beam->adjust = adjust;
        beam++;
    }
}

int root() {
    rsgBindProgramStore(gPS);
    rsgBindProgramRaster(gPR);
    float speedbump;

    newOffset = xOffset*2;
    speedbump = newOffset != oldOffset ? 0.25 : 1.0;
    rsgClearColor(0.0f, 0.f, 0.f,1.0f);

    if(newOffset != oldOffset
            || oldAdjust.x != adjust.x
            || oldAdjust.y != adjust.y
            || oldAdjust.z != adjust.z) {
        VertexColor* vert = vertexColors;
        bool useAdjust = adjust.x >= 0;
        for(int i=0; i<numVertColors; i++) {
            vert->offsetX = -xOffset/2.0;
            vert->realColor = vert->color;
            if (useAdjust) {
                float grey = 0.3 * vert->color.x + 0.59 * vert->color.y + 0.11 * vert->color.z;
                vert->realColor.x = grey;
                vert->realColor.y = grey;
                vert->realColor.z = grey;
            }
            vert->adjust = adjust;
            vert++;
        }
    }

    rsgBindProgramVertex(vertBg);
    rsgBindProgramFragment(fragBg);

    rsgDrawMesh(gBackgroundMesh);

    Particle_t* beam = beamParticles;
    Particle_t* particle = dotParticles;

    for (int i=0; i<numBeamParticles; i++) {
        if(beam->position.x/beam->position.z > 0.5) {
            beam->position.x = -1.0;
        }
        if(beam->position.y > 1.15) {
            beam->position.y = -1.15;
            beam->position.x = rsRand(-1.25f, 1.25f);
        } else {
            beam->position.y += yzBeamSpeed * beam->position.z * speedbump;
        }
        beam->position.x += zxBeamSpeed * beam->position.z * speedbump;
        beam->offsetX = newOffset;
        beam->adjust = adjust;
        beam++;
    }

    for(int i=0; i<numDotParticles; i++) {
        if(particle->position.x > dotMaxX(particle->position.z)) {
            particle->position.x = dotMinX(particle->position.z);
        }

        if(particle->position.y > 1.25) {
            particle->position.y = -1.25;
            particle->position.x = rsRand(dotMinX(particle->position.z),
                    dotMaxX(particle->position.z));

        } else {
            particle->position.y += yzParticleSpeed * particle->position.z * speedbump;
        }

        particle->offsetX = newOffset;
        particle->position.x += zxParticleSpeed * particle->position.z * speedbump;
        particle->adjust = adjust;
        particle++;
    }

    rsgBindProgramVertex(vertDots);
    rsgBindProgramFragment(fragDots);

    rsgBindTexture(fragDots, 0, textureBeam);
    rsgDrawMesh(beamMesh);

    rsgBindTexture(fragDots, 0, textureDot);
    rsgDrawMesh(dotMesh);

    oldOffset = newOffset;
    oldAdjust = adjust;

    return 66 * speedbump;
}
